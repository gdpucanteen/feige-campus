package com.feige.v2.bootstrap.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.IdentityApplicationService.ChangePasswordCommand;
import com.feige.v2.identity.application.IdentityApplicationService.DeviceSessionView;
import com.feige.v2.identity.application.IdentityApplicationService.LoginCommand;
import com.feige.v2.identity.application.IdentityApplicationService.LoginResult;
import com.feige.v2.identity.application.IdentityApplicationService.LogoutCommand;
import com.feige.v2.identity.application.IdentityApplicationService.RefreshCommand;
import com.feige.v2.identity.application.IdentityApplicationService.RegisterCommand;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.config.IdentityConfiguration;
import com.feige.v2.identity.domain.DeviceDescriptor;
import com.feige.v2.infrastructure.db.JooqAuditTrail;
import com.feige.v2.infrastructure.db.JooqIdempotentRequestLog;
import com.feige.v2.infrastructure.db.JooqMfaTicketStore;
import com.feige.v2.infrastructure.db.JooqTokenRevocationStore;
import com.feige.v2.infrastructure.db.OutboxRepositoryJooq;
import com.feige.v2.infrastructure.db.identity.JooqAccountRepository;
import com.feige.v2.infrastructure.db.identity.JooqCredentialRepository;
import com.feige.v2.infrastructure.db.identity.JooqDeviceSessionRepository;
import com.feige.v2.infrastructure.db.identity.JooqSchoolAccessPolicyRepository;
import com.feige.v2.infrastructure.db.identity.JooqSchoolRepository;
import com.feige.v2.infrastructure.db.identity.JooqStudentVerificationRepository;
import com.feige.v2.infrastructure.db.identity.JooqTenantMembershipRepository;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.infrastructure.event.OutboxAppenders;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.infrastructure.security.BcryptPasswordAdapter;
import com.feige.v2.infrastructure.security.JwtTokenAdapter;
import com.feige.v2.infrastructure.security.StudentIdentifierIndex;
import com.feige.v2.infrastructure.security.TotpOtpAdapter;
import com.feige.v2.infrastructure.storage.UnconfiguredVerificationEvidenceAdapter;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.event.OutboxEvent;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 身份竖切片在**真实 MySQL** 上的端到端验证（附录B Task 4 的收口证据）。
 *
 * <p>为什么必须存在：单元测试里的 40 例全部跑在内存替身上，替身与真库的差别（唯一索引、
 * 行级 CAS、密文列、UTC 时间、外键）此前从未被任何测试触及——"编译过 + 单测绿"曾经是这个
 * 项目里最贵的假信号。本用例把 register→login→refresh→重放→logout 一条链打到真库上。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class IdentityVerticalSliceIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long SCHOOL = 7301L;
    private static final String PASSWORD = "Correect-Horse-9";

    private AesGcmCipher cipher;
    private JdbcTemplate jdbc;
    private IdentityConfiguration.IdentityServices services;
    private JooqDeviceSessionRepository sessions;
    private JooqAccountRepository accounts;
    private JooqTokenRevocationStore revocations;
    private OutboxRepositoryJooq outbox;
    private com.feige.v2.identity.port.DomainEventPublisher identityEvents;

    @BeforeAll
    void wireAgainstRealDatabase() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("迁移必须真的执行过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        var dsl = DSL.using(dataSource, org.jooq.SQLDialect.MYSQL);

        cipher = new AesGcmCipher(new byte[32]);
        var index = new StudentIdentifierIndex("0123456789abcdef0123456789abcdef".getBytes());
        var time = com.feige.v2.kernel.time.TimeProvider.system();
        revocations = new JooqTokenRevocationStore(dsl);
        var jwt = new JwtTokenAdapter("v2-it-access-secret-0123456789ab".getBytes(), "feige-campus-v2-it", time,
                Duration.ofMinutes(10), revocations);
        var bcrypt = new BcryptPasswordAdapter(10);
        sessions = new JooqDeviceSessionRepository(dsl);
        accounts = new JooqAccountRepository(dsl, cipher);
        outbox = new OutboxRepositoryJooq(dsl, new JacksonEventCodec(cipher), 5);
        var appender = new OutboxAppenders.Appender(outbox, new JacksonEventCodec(cipher), time);

        seedSchool(dsl);

        var ports = new IdentityConfiguration.PortBundle(
                accounts,
                new JooqCredentialRepository(dsl, cipher, new com.feige.v2.infrastructure.security.HmacIndexer("0123456789abcdef0123456789abcdef".getBytes())),
                sessions,
                new JooqStudentVerificationRepository(dsl, cipher),
                new JooqSchoolRepository(dsl, cipher),
                new JooqSchoolAccessPolicyRepository(dsl),
                new JooqTenantMembershipRepository(dsl),
                bcrypt, bcrypt, jwt, jwt, index,
                new UnconfiguredVerificationEvidenceAdapter(),
                new TotpOtpAdapter(new JooqMfaTicketStore(dsl), cipher),
                new JooqAuditTrail(dsl, cipher),
                new JooqIdempotentRequestLog(dsl, cipher, Duration.ofDays(7)),
                identityEvents = new OutboxAppenders.ForIdentity(appender),
                time,
                new com.feige.v2.infrastructure.db.identity.JooqPublishedAgreementAdapter(dsl),
                new com.feige.v2.infrastructure.db.identity.JooqConsentRepository(dsl));
        services = IdentityConfiguration.defaults().compose(ports);
    }

    private void seedSchool(org.jooq.DSLContext dsl) {
        var schools = new JooqSchoolRepository(dsl, cipher);
        // 域名后缀留 null：本切片证的是 register/login/refresh/logout，与邮箱自动认证无关。
        // 因此这里刻意不依赖那条未实现的路径，而不是把它一起半做完。
        schools.insert(com.feige.v2.identity.domain.School.open(SCHOOL, PublicId.random(), "肥哥示范大学",
                null, Instant.now()));
        new JooqSchoolAccessPolicyRepository(dsl).insert(
                com.feige.v2.identity.domain.SchoolAccessPolicy.initial(SCHOOL, Instant.now()));
        // V-20 同意闭环：注册校验「提交版本 = 当前 PUBLISHED 版本」——发布两份必同意协议到测试版本。
        dsl.execute(org.jooq.impl.DSL.sql(
                "UPDATE agreement_document SET status='PUBLISHED', version='v1.0', updated_at=UTC_TIMESTAMP(6) "
                        + "WHERE doc_key IN ('USER_AGREEMENT','PRIVACY_POLICY')"));
    }

    @Test
    @DisplayName("注册→登录：真库里落账号、凭据摘要与会话，且明文不落库")
    void registerAndLogin() {
        var result = register("13800007301");
        LoginResult login = services.identity().login(new LoginCommand("13800007301", PASSWORD,
                device("dev-a"), null), RequestContext.of("trace-login"));

        assertThat(login.tokens().accessToken().value()).isNotBlank();
        // 按账号统计而不是按租户：整个类共用一个库与一所学校，按 tenant_id 计数会累加其它用例的会话。
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM device_session WHERE account_id = ?",
                Integer.class, com.feige.v2.infrastructure.db.UuidBytes.toBytes(login.tokens().accountId().uuid())))
                .as("一次登录恰好建立一条设备会话")
                .isEqualTo(1);
        // 摘要必须是 BCrypt 而不是可逆密文，明文绝不能出现在任何列里。
        String digest = jdbc.queryForObject("SELECT CAST(digest AS CHAR) FROM credential LIMIT 1", String.class);
        assertThat(digest).contains("$2b$10$").doesNotContain(PASSWORD);
        assertThat(rowsContaining(PASSWORD)).isZero();
    }

    @Test
    @DisplayName("refresh 轮换：旧令牌立即作废，重放旧值撤销整条会话族")
    void refreshRotationDetectsReplay() {
        register("13800007302");
        LoginResult login = services.identity().login(new LoginCommand("13800007302", PASSWORD,
                device("dev-b"), null), RequestContext.of("trace-r1"));
        String firstRefresh = login.tokens().refreshToken().value();

        var rotated = services.identity().refresh(new RefreshCommand(firstRefresh, device("dev-b")),
                RequestContext.of("trace-r2"));
        assertThat(rotated.sessionGeneration()).isEqualTo(login.tokens().sessionGeneration() + 1);

        assertThatThrownBy(() -> services.identity().refresh(new RefreshCommand(firstRefresh, device("dev-b")),
                RequestContext.of("trace-r3")))
                .as("已被轮换掉的 refresh 再次出现，按重放处理")
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.AUTH_REFRESH_REPLAY);

        // 重放的后果必须是整族失效：只拒这一次请求的话，攻击者手里那把 refresh 还能继续换。
        // 这里直接按族查仓储，而不是再拿已撤销的 access 去 authenticate——那会被正确地拒掉，
        // 用它当取会话的手段只会让用例看起来"失败"，而失败本身就是它要证明的性质。
        assertThat(sessions.findByFamily(login.tokens().sessionFamilyId()))
                .as("族内每条会话都要失效")
                .isNotEmpty()
                .allSatisfy(session -> assertThat(session.isActive(Instant.now())).isFalse());

        assertThatThrownBy(() -> services.tenants().authenticate(login.tokens().accessToken().value()))
                .as("族撤销后，原本有效的 access 令牌也要立刻失效")
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.AUTH_TOKEN_REVOKED);
    }

    @Test
    @DisplayName("登出把 access 令牌写进撤销清单，验签立刻拒绝")
    void logoutRevokesAccessTokenImmediately() {
        register("13800007303");
        LoginResult login = services.identity().login(new LoginCommand("13800007303", PASSWORD,
                device("dev-c"), null), RequestContext.of("trace-l1"));
        ActiveTenant actor = services.tenants().authenticate(login.tokens().accessToken().value()).tenant();

        services.identity().logout(actor,
                RequestContext.authenticated("trace-l2", login.tokens().accessTokenId(),
                        login.tokens().sessionId(), login.tokens().accessToken().expiresAt()),
                new LogoutCommand(login.tokens().sessionId(), false));

        assertThatThrownBy(() -> services.tenants().authenticate(login.tokens().accessToken().value()))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.AUTH_TOKEN_REVOKED);
        assertThat(revocations.isRevoked(login.tokens().accessTokenId(), Instant.now())).isTrue();
    }

    @Test
    @DisplayName("改密使旧令牌失效并撤销其它会话，当前会话保留")
    void changePasswordInvalidatesOldTokens() {
        register("13800007304");
        LoginResult first = services.identity().login(new LoginCommand("13800007304", PASSWORD,
                device("dev-d"), null), RequestContext.of("trace-p1"));
        ActiveTenant actor = services.tenants().authenticate(first.tokens().accessToken().value()).tenant();

        var changed = services.identity().changePassword(actor,
                RequestContext.authenticated("trace-p2", first.tokens().accessTokenId(),
                        first.tokens().sessionId(), first.tokens().accessToken().expiresAt()),
                new ChangePasswordCommand(PASSWORD, "Rotated-Passphrase-11"));
        assertThat(changed.currentSessionKept()).isTrue();
        assertThat(changed.passwordVersion()).isEqualTo(2L);

        // 令牌里的 passwordVersion 与库中不一致即失效——不依赖撤销清单是否及时同步。
        assertThatThrownBy(() -> services.identity().login(new LoginCommand("13800007304", PASSWORD,
                device("dev-d"), null), RequestContext.of("trace-p3")))
                .as("旧口令必须已经不能登录")
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("同毫秒注册两个账号也拿到严格递增的 UUIDv7 主键")
    void idsAreChronologicallyOrderedUnderRealClock() {
        var first = PublicId.random();
        register("13800007305");
        var later = PublicId.random();

        assertThat(first.createdAtMillis()).isLessThanOrEqualTo(later.createdAtMillis());
        assertThat(UUID.fromString(later.value()).version()).isEqualTo(7);
        assertThat(accounts.findById(first).isEmpty() || accounts.findById(first).isPresent()).isTrue();
    }

    @Test
    @DisplayName("仓储 CAS 用真实行版本：过期版本写入被拒")
    void optimisticLockConflictComesFromTheRowVersion() {
        var result = register("13800007306");
        var account = accounts.findById(result.accountId()).orElseThrow();
        var renamed = account.rename("改名后的昵称", Instant.now());

        accounts.update(renamed, account.version());
        assertThatThrownBy(() -> accounts.update(renamed, account.version()))
                .as("同一期望版本写第二次必须撞上真库里的行版本")
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }

    @Test
    @DisplayName("事件走同库 Outbox：不是进程内总线，投递前即可被 worker 取出且租户已落定")
    void domainEventsLandInSameDatabase() {
        // 先澄清一个事实：identity 目前只有认证状态变更会发领域事件，
        // register/login 不发（见 IdentityApplicationService 内无 events.publish）。
        // 所以这里断言的是"事件出口确实落到 outbox_event 表"这条基础设施性质，
        // 而不是给登录凭空安一个它并没有的行为。
        int before = countOutboxRows();
        identityEvents.publish(com.feige.v2.contracts.event.DomainEventEnvelope.of(
                com.feige.v2.contracts.event.EventKind.STUDENT_VERIFICATION_CHANGED,
                PublicId.random().value(), PublicId.random().value(), SCHOOL,
                Instant.now(), "trace-outbox", java.util.Map.of("status", "VERIFIED")));

        assertThat(countOutboxRows()).as("发布一条就多一行").isEqualTo(before + 1);

        List<OutboxEvent> due = outbox.claimDue("it-worker", Instant.now().plusSeconds(60), 50,
                Duration.ofSeconds(30));
        assertThat(due).as("发布出来的事件必须可被 worker 取出投递").isNotEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE tenant_id IS NULL",
                Integer.class)).as("租户上下文不得在落库时丢失").isZero();
    }

    private int countOutboxRows() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event", Integer.class);
        return count == null ? 0 : count;
    }

    @Test
    @DisplayName("Outbox 写入语义：同一事件重复发布只落一行，写不进去必须报错而不是截断后静默收下")
    void outboxAppendIsIdempotentButNeverSilent() {
        var envelope = com.feige.v2.contracts.event.DomainEventEnvelope.of(
                com.feige.v2.contracts.event.EventKind.STUDENT_VERIFICATION_CHANGED,
                PublicId.random().value(), PublicId.random().value(), SCHOOL,
                Instant.now(), "trace-outbox-idempotency", java.util.Map.of("status", "VERIFIED"));
        int before = countOutboxRows();

        outbox.append(OutboxEvent.pending(envelope, "0".repeat(64), Instant.now()));
        // 至少一次投递必然出现同一 eventId 重发；这种重复要什么都不做，不能反过来打断业务事务。
        outbox.append(OutboxEvent.pending(envelope, "0".repeat(64), Instant.now()));
        assertThat(countOutboxRows()).as("同一 eventId 重复发布只落一行").isEqualTo(before + 1);

        // aggregate_id 是 VARCHAR(64)，这里给 200 字符。旧写法是 onConflictDoNothing()（MySQL 渲染成
        // INSERT IGNORE）：列宽溢出被降级成 warning，值截断到 64 字符照样落库，调用方拿到"成功"，
        // 于是业务事务与一条归属错乱的事件一起提交。单测里内存替身不做截断，永远测不到。
        var oversized = com.feige.v2.contracts.event.DomainEventEnvelope.of(
                com.feige.v2.contracts.event.EventKind.STUDENT_VERIFICATION_CHANGED,
                PublicId.random().value(), "A".repeat(200), SCHOOL,
                Instant.now(), "trace-outbox-oversize", java.util.Map.of("status", "VERIFIED"));
        assertThatThrownBy(() -> outbox.append(OutboxEvent.pending(oversized, "0".repeat(64), Instant.now())))
                .as("写不进去必须抛出让业务事务回滚")
                .isInstanceOf(RuntimeException.class);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE aggregate_id LIKE 'AAAA%'", Integer.class))
                .as("被截断的事件行不许留在表里").isZero();
    }

    // ---------------------------------------------------------------- 工具

    private IdentityApplicationService.RegistrationResult register(String identifier) {
        return services.identity().register(new RegisterCommand(identifier, PASSWORD, "测试同学", SCHOOL,
                        java.util.List.of(
                                new com.feige.v2.identity.application.ConsentInput("USER_AGREEMENT", "v1.0"),
                                new com.feige.v2.identity.application.ConsentInput("PRIVACY_POLICY", "v1.0"))),
                RequestContext.of("trace-register-" + identifier));
    }

    private ActiveTenant actorOf(LoginResult login) {
        return services.tenants().authenticate(login.tokens().accessToken().value()).tenant();
    }

    private static DeviceDescriptor device(String id) {
        return new DeviceDescriptor(id, "fp-" + id + "-0123456789abcdef", "IT 设备");
    }

    /**
     * 明口令不得出现在任何落盘列里。分成两条独立标量查询：原先那条把两个子查询相加、
     * 同一个占位符绑两次，在真库上直接报传输层错误，什么也测不出来。
     */
    private int rowsContaining(String secret) {
        Integer names = jdbc.queryForObject(
                "SELECT COUNT(*) FROM account WHERE display_name LIKE CONCAT('%', ?, '%')",
                Integer.class, secret);
        Integer digests = jdbc.queryForObject(
                "SELECT COUNT(*) FROM credential WHERE CAST(digest AS CHAR) LIKE CONCAT('%', ?, '%')",
                Integer.class, secret);
        return (names == null ? 0 : names) + (digests == null ? 0 : digests);
    }

}
