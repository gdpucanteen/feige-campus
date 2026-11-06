package com.feige.v2.bootstrap.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.feige.v2.identity.application.IdentityApplicationService.LoginCommand;
import com.feige.v2.identity.application.IdentityApplicationService.LoginResult;
import com.feige.v2.identity.application.IdentityApplicationService.RegisterCommand;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.config.IdentityConfiguration;
import com.feige.v2.identity.config.IdentityConfiguration.PortBundle;
import com.feige.v2.identity.domain.DeviceDescriptor;
import com.feige.v2.identity.domain.LoginLockPolicy;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.infrastructure.db.JooqAuditTrail;
import com.feige.v2.infrastructure.db.JooqIdempotentRequestLog;
import com.feige.v2.infrastructure.db.JooqMfaTicketStore;
import com.feige.v2.infrastructure.db.JooqTokenRevocationStore;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.OutboxRepositoryJooq;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.db.identity.JooqAccountRepository;
import com.feige.v2.infrastructure.db.identity.JooqCredentialRepository;
import com.feige.v2.infrastructure.db.identity.JooqDeviceSessionRepository;
import com.feige.v2.infrastructure.db.identity.JooqLoginStateRepository;
import com.feige.v2.infrastructure.db.identity.JooqSchoolAccessPolicyRepository;
import com.feige.v2.infrastructure.db.identity.JooqSchoolRepository;
import com.feige.v2.infrastructure.db.identity.JooqStudentVerificationRepository;
import com.feige.v2.infrastructure.db.identity.JooqTenantMembershipRepository;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.infrastructure.event.OutboxAppenders;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.security.BcryptPasswordAdapter;
import com.feige.v2.infrastructure.security.HmacIndexer;
import com.feige.v2.infrastructure.security.JwtTokenAdapter;
import com.feige.v2.infrastructure.security.StudentIdentifierIndex;
import com.feige.v2.infrastructure.security.TotpOtpAdapter;
import com.feige.v2.infrastructure.storage.UnconfiguredVerificationEvidenceAdapter;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 登录锁定持久化（HANDOFF §2.1）的真库竖切片。
 *
 * <p>为什么必须真库：锁定语义的关键行为全部落在 SQL 层——首败 INSERT 与并发首败的
 * 主键冲突转条件更新、CAS 落空的重读重试、锁定的 DATETIME(6)×UTC 窗口比较、
 * 成功清零的绝对态写入。内存替身证明不了这些。
 *
 * <p>策略用 {@code withLoginLock(3, 3s)} 收紧：阈值与时长来自策略对象而非硬编码
 * （标准 5×15min 的同等路径由单测覆盖），真库里等 15 分钟不现实。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LoginLockoutVerticalSliceIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long SCHOOL = 8101L;
    private static final String PASSWORD = "Lockout-Pass-1";
    private static final byte[] HMAC_KEY = "0123456789abcdef0123456789abcdef".getBytes();
    private static final Duration LOCK_FOR = Duration.ofSeconds(3);
    private static final int MAX_ATTEMPTS = 3;

    private JdbcTemplate jdbc;
    private IdentityConfiguration.IdentityServices services;

    @BeforeAll
    void wireAgainstRealDatabase() {
        // 池化 + ThreadLocalTransactionProvider：与生产 V2JooqTransactionConfiguration 同构。
        // 换成 DSL.using(dataSource, dialect) 会让整个类起不来——V2TestSchemas 里那条装配自证
        // 实测那种装配"边界真开真提交，但语句不在里面"，本类的锁定/清零断言就全成空转。
        javax.sql.DataSource dataSource = V2TestSchemas.pooledDataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("迁移必须真的执行过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        var dsl = V2TestSchemas.transactionalDsl(dataSource);

        var cipher = new AesGcmCipher(new byte[32]);
        var index = new StudentIdentifierIndex(HMAC_KEY);
        var time = TimeProvider.system();
        var revocations = new JooqTokenRevocationStore(dsl);
        var jwt = new JwtTokenAdapter("v2-it-access-secret-0123456789ab".getBytes(), "feige-campus-v2-it", time,
                Duration.ofMinutes(10), revocations);
        var bcrypt = new BcryptPasswordAdapter(10);
        var appender = new OutboxAppenders.Appender(
                new OutboxRepositoryJooq(dsl, new JacksonEventCodec(cipher), 5),
                new JacksonEventCodec(cipher), time);

        new JooqSchoolRepository(dsl, cipher).insert(
                com.feige.v2.identity.domain.School.open(SCHOOL, PublicId.random(), "锁定示范大学", null,
                        Instant.now()));
        new JooqSchoolAccessPolicyRepository(dsl).insert(
                com.feige.v2.identity.domain.SchoolAccessPolicy.initial(SCHOOL, Instant.now()));
        // V-20 同意闭环：注册校验只认 PUBLISHED 版本——发布两份必同意协议到测试版本。
        dsl.execute(org.jooq.impl.DSL.sql(
                "UPDATE agreement_document SET status='PUBLISHED', version='v1.0', updated_at=UTC_TIMESTAMP(6) "
                        + "WHERE doc_key IN ('USER_AGREEMENT','PRIVACY_POLICY')"));

        UnitOfWork unitOfWork = new JooqUnitOfWork(dsl);
        var ports = new PortBundle(
                new JooqAccountRepository(dsl, cipher),
                new JooqCredentialRepository(dsl, cipher, new HmacIndexer(HMAC_KEY)),
                new JooqDeviceSessionRepository(dsl),
                new JooqStudentVerificationRepository(dsl, cipher),
                new JooqSchoolRepository(dsl, cipher),
                new JooqSchoolAccessPolicyRepository(dsl),
                new JooqTenantMembershipRepository(dsl),
                bcrypt, bcrypt, jwt, jwt, index,
                new UnconfiguredVerificationEvidenceAdapter(),
                new TotpOtpAdapter(new JooqMfaTicketStore(dsl), cipher),
                new JooqAuditTrail(dsl, cipher),
                new JooqIdempotentRequestLog(dsl, cipher, Duration.ofDays(7)),
                new OutboxAppenders.ForIdentity(appender),
                time,
                new com.feige.v2.infrastructure.db.identity.JooqPublishedAgreementAdapter(dsl),
                new com.feige.v2.infrastructure.db.identity.JooqConsentRepository(dsl));
        services = IdentityConfiguration.defaults()
                .withLoginLock(new LoginLockPolicy(MAX_ATTEMPTS, LOCK_FOR))
                .compose(ports, new JooqLoginStateRepository(dsl), unitOfWork);
        // 装配自证：本类的"锁定清零 / 成功清零 / 失败不留半提交"全都要靠工作单元真回滚才成立。
        V2TestSchemas.assertUnitOfWorkBoundaryIsLive(dataSource, dsl, unitOfWork, "probe_lockout_boundary");
    }

    @Test
    @DisplayName("连续错口令达到阈值锁定：锁定期内正确口令也被拒，锁过期后恢复，成功清零")
    void lockWindowRejectsCorrectPasswordThenRecovers() {
        String identifier = "lock-recover";
        byte[] accountKey = register(identifier);

        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            int which = attempt;
            assertThatThrownBy(() -> wrongLogin(identifier, which))
                    .as("第 %d 次错口令按 401 拒绝", which)
                    .isInstanceOf(V2Exception.class)
                    .extracting(ex -> ((V2Exception) ex).errorCode())
                    .isEqualTo(ErrorCode.AUTH_INVALID_CREDENTIALS);
        }

        // 锁定落在 principal_login_state：计数清零 + locked_until 在未来（V8 表结构）。
        LoginStateRow locked = loginStateRow(accountKey);
        assertThat(locked.failedAttempts()).as("锁定生效时计数清零").isZero();
        assertThat(locked.lockedUntil()).as("locked_until 必须已写入且在未来").isNotNull()
                .isAfter(Instant.now());

        // 锁定期内即便口令正确也拒绝。锁定分支先做等时校验再回 LOGIN_LOCKED（IdentityApplicationService
        // 登录主路径）：明确告知持有人剩余锁定时长，帮助合法用户安排重试；错口令路径仍按 401 掩码，
        // 不存在的登录名走假校验——枚举阻抗在两端都已处理，锁定态本身是攻击者自己触发的。
        assertThatThrownBy(() -> services.identity().login(
                new LoginCommand(identifier, PASSWORD, device("dev-recover"), null),
                RequestContext.of("trace-locked-correct")))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.LOGIN_LOCKED);

        // 锁过期：正确口令恢复登录；成功登录清零持久化状态。
        sleepPastLock();
        LoginResult login = services.identity().login(
                new LoginCommand(identifier, PASSWORD, device("dev-recover"), null),
                RequestContext.of("trace-recovered"));
        assertThat(login.tokens().accessToken().value()).isNotBlank();

        LoginStateRow cleared = loginStateRow(accountKey);
        assertThat(cleared.lockedUntil()).as("成功登录必须清掉 locked_until").isNull();
        assertThat(cleared.failedAttempts()).as("成功登录必须清零计数").isZero();
    }

    @Test
    @DisplayName("未达阈值前成功登录重置预算：清零后重新累计，不与旧计数叠加")
    void successBeforeThresholdResetsBudget() {
        String identifier = "lock-reset";
        byte[] accountKey = register(identifier);

        assertThatThrownBy(() -> wrongLogin(identifier, 1)).isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> wrongLogin(identifier, 2)).isInstanceOf(V2Exception.class);
        assertThat(loginStateRow(accountKey).failedAttempts()).isEqualTo(2);

        services.identity().login(new LoginCommand(identifier, PASSWORD, device("dev-reset"), null),
                RequestContext.of("trace-reset-ok"));
        assertThat(loginStateRow(accountKey).failedAttempts()).as("成功登录清零").isZero();

        assertThatThrownBy(() -> wrongLogin(identifier, 3)).isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> wrongLogin(identifier, 4)).isInstanceOf(V2Exception.class);
        assertThat(loginStateRow(accountKey).failedAttempts())
                .as("预算重置后重新累计，未与旧计数叠加")
                .isEqualTo(2);
        assertThat(loginStateRow(accountKey).lockedUntil()).isNull();

        services.identity().login(new LoginCommand(identifier, PASSWORD, device("dev-reset"), null),
                RequestContext.of("trace-reset-ok-2"));
    }

    @Test
    @DisplayName("并发错口令共享同一预算：只出 AUTH_INVALID_CREDENTIALS，绝不外泄 OPTIMISTIC_LOCK_CONFLICT")
    void concurrentFailuresNeverSurfaceOptimisticLockConflict() throws Exception {
        String identifier = "lock-race";
        byte[] accountKey = register(identifier);

        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ErrorCode>> results = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                int which = i;
                results.add(pool.submit((Callable<ErrorCode>) () -> {
                    start.await();
                    try {
                        wrongLogin(identifier, which);
                        throw new AssertionError("错口令必须被拒绝");
                    } catch (V2Exception ex) {
                        return ex.errorCode();
                    }
                }));
            }
            start.countDown();
            for (Future<ErrorCode> result : results) {
                assertThat(result.get()).as("并发失败路径只允许 401，不允许假 409（HANDOFF §2.1）")
                        .isEqualTo(ErrorCode.AUTH_INVALID_CREDENTIALS);
            }
        } finally {
            pool.shutdownNow();
        }

        LoginStateRow row = loginStateRow(accountKey);
        assertThat(row.failedAttempts() < MAX_ATTEMPTS || row.lockedUntil() != null)
                .as("行状态必须自洽：未锁定则计数在阈值内，锁定则计数已清零（%s）", row)
                .isTrue();
    }

    // ---------------------------------------------------------------- 工具

    /** 注册并返回 account_id 的 BINARY(16) 形态：principal_login_state 的主键就是它。 */
    private byte[] register(String identifier) {
        var result = services.identity().register(
                new RegisterCommand(identifier, PASSWORD, "锁定测试同学", SCHOOL,
                        java.util.List.of(
                                new com.feige.v2.identity.application.ConsentInput("USER_AGREEMENT", "v1.0"),
                                new com.feige.v2.identity.application.ConsentInput("PRIVACY_POLICY", "v1.0"))),
                RequestContext.of("trace-register-" + identifier));
        return UuidBytes.toBytes(result.accountId().uuid());
    }

    private record LoginStateRow(int failedAttempts, Instant lockedUntil) {
    }

    /** 读回与 V8 列结构一致的行：DATETIME(6) 按 UTC 还原（与 IdentityValues 同一约定）。 */
    private LoginStateRow loginStateRow(byte[] accountKey) {
        return jdbc.queryForObject(
                "SELECT failed_attempts, locked_until FROM principal_login_state WHERE account_id = ?",
                (rs, rowNum) -> {
                    LocalDateTime lockedUntil = rs.getObject("locked_until", LocalDateTime.class);
                    return new LoginStateRow(rs.getInt("failed_attempts"),
                            lockedUntil == null ? null : lockedUntil.toInstant(ZoneOffset.UTC));
                }, accountKey);
    }

    private void sleepPastLock() {
        try {
            Thread.sleep(LOCK_FOR.toMillis() + 500);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待锁过期时被中断", interrupted);
        }
    }

    private void wrongLogin(String identifier, int which) {
        services.identity().login(
                new LoginCommand(identifier, "Wrong-Pass-" + which, device("dev-wrong-" + which), null),
                RequestContext.of("trace-wrong-" + which));
    }

    private static DeviceDescriptor device(String id) {
        return new DeviceDescriptor(id, "fp-" + id + "-0123456789abcdef", "锁定 IT 设备");
    }
}
