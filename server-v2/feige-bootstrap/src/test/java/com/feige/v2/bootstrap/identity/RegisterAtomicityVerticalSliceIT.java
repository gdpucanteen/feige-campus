package com.feige.v2.bootstrap.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import com.feige.v2.identity.application.IdentityApplicationService;
import com.feige.v2.identity.application.IdentityApplicationService.RegisterCommand;
import com.feige.v2.identity.application.RequestContext;
import com.feige.v2.identity.config.IdentityConfiguration;
import com.feige.v2.identity.config.IdentityConfiguration.PortBundle;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.infrastructure.db.JooqAuditTrail;
import com.feige.v2.infrastructure.db.JooqIdempotentRequestLog;
import com.feige.v2.infrastructure.db.JooqMfaTicketStore;
import com.feige.v2.infrastructure.db.JooqTokenRevocationStore;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.OutboxRepositoryJooq;
import com.feige.v2.infrastructure.db.identity.JooqAccountRepository;
import com.feige.v2.infrastructure.db.identity.JooqConsentRepository;
import com.feige.v2.infrastructure.db.identity.JooqCredentialRepository;
import com.feige.v2.infrastructure.db.identity.JooqDeviceSessionRepository;
import com.feige.v2.infrastructure.db.identity.JooqLoginStateRepository;
import com.feige.v2.infrastructure.db.identity.JooqPublishedAgreementAdapter;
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
 * 注册原子性（HANDOFF §2.2）的真库竖切片。
 *
 * <p>要证的是"三步写在<b>同一个</b> MySQL 事务里"这一物理事实：
 * <ul>
 *   <li>用"动作成功后、提交前抛异常"的 UnitOfWork 装饰器把回滚逼出来——三步写已全部
 *       进入同一事务，任何一步之后崩溃都不得留下行（旧实现会留下被 identifierTaken
 *       永久占住登录名的死号）；</li>
 *   <li>并发注册同登录名：胜出方成功、落败方拿稳定 CONFLICT（唯一键兜底），不是 500，
 *       且落败方在事务内已写入的 account 行一并回滚。</li>
 * </ul>
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RegisterAtomicityVerticalSliceIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long SCHOOL = 8201L;
    private static final String PASSWORD = "Atomic-Pass-2026";

    private AesGcmCipher cipher;
    private JdbcTemplate jdbc;
    private org.jooq.DSLContext dsl;
    private IdentityConfiguration.PortBundle ports;
    private IdentityConfiguration configuration;

    @BeforeAll
    void wireAgainstRealDatabase() {
        DriverManagerDataSource dataSource = V2TestSchemas.dataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("迁移必须真的执行过").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        // 与生产装配（V2JooqTransactionConfiguration）同构：DefaultTransactionProvider 不会把
        // 事务连接线程绑定给"同一 DSLContext 上的后续语句"，三步写会各自自动提交——
        // 本 IT 要证的原子的前提就是这条接线。
        org.jooq.impl.DefaultConfiguration jooqConfiguration = new org.jooq.impl.DefaultConfiguration();
        jooqConfiguration.setConnectionProvider(new org.jooq.impl.DataSourceConnectionProvider(dataSource));
        jooqConfiguration.set(org.jooq.SQLDialect.MYSQL);
        jooqConfiguration.setTransactionProvider(
                new org.jooq.impl.ThreadLocalTransactionProvider(jooqConfiguration.connectionProvider()));
        dsl = DSL.using(jooqConfiguration);

        cipher = new AesGcmCipher(new byte[32]);
        var index = new StudentIdentifierIndex("0123456789abcdef0123456789abcdef".getBytes());
        var time = TimeProvider.system();
        var revocations = new JooqTokenRevocationStore(dsl);
        var jwt = new JwtTokenAdapter("v2-it-access-secret-0123456789ab".getBytes(), "feige-campus-v2-it", time,
                Duration.ofMinutes(10), revocations);
        var bcrypt = new BcryptPasswordAdapter(10);
        var appender = new OutboxAppenders.Appender(
                new OutboxRepositoryJooq(dsl, new JacksonEventCodec(cipher), 5),
                new JacksonEventCodec(cipher), time);

        new JooqSchoolRepository(dsl, cipher).insert(
                com.feige.v2.identity.domain.School.open(SCHOOL, PublicId.random(), "原子示范大学", null,
                        Instant.now()));
        new JooqSchoolAccessPolicyRepository(dsl).insert(
                com.feige.v2.identity.domain.SchoolAccessPolicy.initial(SCHOOL, Instant.now()));
        // V-20 同意闭环：种子协议是 DRAFT，注册校验只认 PUBLISHED——发布到 IT 版本。
        publishAgreements();

        ports = new PortBundle(
                new JooqAccountRepository(dsl, cipher),
                new JooqCredentialRepository(dsl, cipher, new HmacIndexer(
                        "0123456789abcdef0123456789abcdef".getBytes())),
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
                new JooqPublishedAgreementAdapter(dsl),
                new JooqConsentRepository(dsl));
        configuration = IdentityConfiguration.defaults();
    }

    /** IT 的协议发布版本：注册同意校验「提交版本 = 当前 PUBLISHED 版本」。 */
    static final String IT_AGREEMENT_VERSION = "v1.0";

    /** 把注册必同意的两份协议发布到 IT 版本（幂等；V109 种子是 DRAFT，同意校验只认 PUBLISHED）。 */
    private void publishAgreements() {
        jdbc.update("UPDATE agreement_document SET status='PUBLISHED', version=?, updated_at=UTC_TIMESTAMP(6) "
                + "WHERE doc_key IN ('USER_AGREEMENT','PRIVACY_POLICY')", IT_AGREEMENT_VERSION);
    }

    /** V-20 注册同意清单（两条必同意协议 + IT 版本）。 */
    private static java.util.List<com.feige.v2.identity.application.ConsentInput> itConsents() {
        return java.util.List.of(
                new com.feige.v2.identity.application.ConsentInput("USER_AGREEMENT", IT_AGREEMENT_VERSION),
                new com.feige.v2.identity.application.ConsentInput("PRIVACY_POLICY", IT_AGREEMENT_VERSION));
    }

    /**
     * "提交前崩溃"装饰器：动作成功返回后在<b>同一个事务内</b>抛出——
     * 逼出三步写的整体回滚。装饰器自身不做任何存储操作，回滚完全由 jOOQ 事务边界完成。
     */
    private static final class ExplodingBeforeCommit implements UnitOfWork {

        private final UnitOfWork delegate;
        private final IllegalStateException boom =
                new IllegalStateException("模拟提交前崩溃（三步写必须整体回滚）");

        private ExplodingBeforeCommit(UnitOfWork delegate) {
            this.delegate = delegate;
        }

        @Override
        public <T> T inTransaction(Supplier<T> action) {
            return delegate.inTransaction(() -> {
                T result = action.get();
                throw boom;
            });
        }
    }

    @Test
    @DisplayName("提交前崩溃：三步写已在同一事务内，account/credential/membership 全部回滚归零")
    void midwayFailureLeavesNoResidueInAnyTable() {
        long accountsBefore = count("account");
        long credentialsBefore = count("credential");
        long membershipsBefore = count("tenant_membership");
        long consentsBefore = count("user_consent");

        IdentityApplicationService identity = configuration
                .compose(ports, new JooqLoginStateRepository(dsl), new ExplodingBeforeCommit(new JooqUnitOfWork(dsl)))
                .identity();

        assertThatThrownBy(() -> identity.register(
                new RegisterCommand("atomic-boom", PASSWORD, "崩溃注册", SCHOOL, itConsents()),
                RequestContext.of("trace-boom")))
                .as("异常必须原样穿透到调用方")
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("提交前崩溃");

        assertThat(count("account") - accountsBefore).as("account 行必须随事务回滚").isZero();
        assertThat(count("credential") - credentialsBefore).as("credential 行必须随事务回滚").isZero();
        assertThat(count("tenant_membership") - membershipsBefore).as("membership 行必须随事务回滚").isZero();
        // V-20：同意事实与三步写同事务——崩溃同样不得留下无主同意行（否则举证链指向不存在的账号）。
        assertThat(count("user_consent") - consentsBefore).as("user_consent 行必须随事务回滚").isZero();
    }

    @Test
    @DisplayName("重复注册同一登录名：稳定 CONFLICT，第二片的任何行不得残留")
    void duplicateIdentifierIsConflictWithNoResidue() {
        long accountsBefore = count("account");
        long credentialsBefore = count("credential");
        long membershipsBefore = count("tenant_membership");

        IdentityApplicationService identity = normalIdentity();

        identity.register(new RegisterCommand("atomic-dupe", PASSWORD, "首次注册", SCHOOL, itConsents()),
                RequestContext.of("trace-dupe-1"));
        assertThat(count("account") - accountsBefore).isEqualTo(1);

        assertThatThrownBy(() -> identity.register(
                new RegisterCommand("atomic-dupe", PASSWORD, "重复注册", SCHOOL, itConsents()),
                RequestContext.of("trace-dupe-2")))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .as("注册冲突必须落在稳定 409（唯一键兜底 + 预检查同一错误码）")
                .isEqualTo(ErrorCode.CONFLICT);

        assertThat(count("account") - accountsBefore).as("落败方不留 account 行").isEqualTo(1);
        assertThat(count("credential") - credentialsBefore).isEqualTo(1);
        assertThat(count("tenant_membership") - membershipsBefore).isEqualTo(1);
    }

    @Test
    @DisplayName("并发注册同一登录名：恰好一个胜出、落败方稳定 CONFLICT，三表各恰好一行")
    void concurrentRegisterSameIdentifierHasExactlyOneWinner() throws Exception {
        long accountsBefore = count("account");
        long credentialsBefore = count("credential");
        long membershipsBefore = count("tenant_membership");
        IdentityApplicationService identity = normalIdentity();

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Object>> results = new java.util.ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                int which = i;
                results.add(pool.submit((Callable<Object>) () -> {
                    start.await();
                    try {
                        identity.register(
                                new RegisterCommand("atomic-race", PASSWORD, "并发注册-" + which, SCHOOL, itConsents()),
                                RequestContext.of("trace-race-" + which));
                        return Boolean.TRUE;
                    } catch (V2Exception ex) {
                        return ex.errorCode();
                    }
                }));
            }
            start.countDown();
            int winners = 0;
            for (Future<Object> result : results) {
                Object outcome = result.get();
                if (Boolean.TRUE.equals(outcome)) {
                    winners++;
                } else {
                    assertThat(outcome).as("落败方必须拿到稳定 CONFLICT（其余结果即 500 类缺陷）")
                            .isEqualTo(ErrorCode.CONFLICT);
                }
            }
            assertThat(winners).as("并发竞态下恰好一个胜出").isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }

        assertThat(count("account") - accountsBefore).as("落败方的 account 行必须随事务回滚").isEqualTo(1);
        assertThat(count("credential") - credentialsBefore).isEqualTo(1);
        assertThat(count("tenant_membership") - membershipsBefore).isEqualTo(1);
    }

    // ---------------------------------------------------------------- 工具

    private IdentityApplicationService normalIdentity() {
        return configuration.compose(ports, new JooqLoginStateRepository(dsl), new JooqUnitOfWork(dsl)).identity();
    }

    private long count(String table) {
        Long value = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
        return value == null ? 0 : value;
    }
}
