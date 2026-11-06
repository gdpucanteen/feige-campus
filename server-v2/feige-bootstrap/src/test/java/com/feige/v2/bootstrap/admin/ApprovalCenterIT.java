package com.feige.v2.bootstrap.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.JooqUnitOfWork;
import com.feige.v2.infrastructure.db.platform.JooqApprovalRepository;
import com.feige.v2.infrastructure.db.platform.JooqOperationAuditGateway;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.operation.ApprovalApplicationService;
import com.feige.v2.platform.operation.ApprovalRequest;
import com.feige.v2.testutil.V2TestSchemas;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 审批中心（V129）真库证据：迁移、状态机 CAS、决策唯一键、单次消费与事务回滚。
 *
 * <p>单测用替身或记录型连接只能证明 SQL 形状；这里在真 MySQL 上验证的是形状证明不了的性质：
 * {@code version} CAS 在并发下真的只有一笔成功、唯一键真的挡住同人两票、
 * 执行动作抛错时审批单不会被烧掉（事务边界真的回滚）。
 */
@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("审批中心（真库）：迁移、CAS、唯一票、单次消费与回滚")
class ApprovalCenterIT {

    @Container
    private static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql();

    private static final long TENANT = 8101L;
    private static final long OTHER_TENANT = 8102L;
    private static final Instant T0 = Instant.parse("2026-10-31T02:00:00Z");
    private static final byte[] CIPHER_KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final PublicId TARGET = PublicId.random();
    private static final PublicId REQUESTER = PublicId.random();
    private static final PublicId REVIEWER_A = PublicId.random();
    private static final PublicId REVIEWER_B = PublicId.random();

    private static DataSource dataSource;
    private static JdbcTemplate jdbc;
    private static DSLContext dsl;
    private static TimeProvider.MutableTimeProvider time;
    private static ApprovalApplicationService approvals;

    @BeforeAll
    static void wire() {
        dataSource = V2TestSchemas.pooledDataSource(MYSQL);
        assertThat(V2TestSchemas.migrate(dataSource)).as("Flyway 必须真的跑过（含 V129）").isPositive();
        jdbc = new JdbcTemplate(dataSource);
        dsl = V2TestSchemas.transactionalDsl(dataSource);
        JooqUnitOfWork unitOfWork = new JooqUnitOfWork(dsl);
        V2TestSchemas.assertUnitOfWorkBoundaryIsLive(dataSource, dsl, unitOfWork, "approval_it_probe");
        time = TimeProvider.mutable(T0);
        approvals = new ApprovalApplicationService(new JooqApprovalRepository(dsl),
                new AdminAuditService(new JooqOperationAuditGateway(dsl, new AesGcmCipher(CIPHER_KEY)), time),
                unitOfWork, time,
                // 本 IT 的主题是审批裁决（分级/四眼/单次执行），提醒链路由
                // ApprovalReminderNotificationIT 单独端到端验，这里挂空实现避免串题。
                (request, reason, alreadyReviewed) -> { });
    }

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM operation_approval_decision");
        jdbc.update("DELETE FROM operation_approval");
        jdbc.update("DELETE FROM operation_audit");
        time.set(T0);
    }

    @Test
    @DisplayName("申请落库：金额 ≥ ¥1000 两票、状态 PENDING、审计留痕")
    void createPersistsTierAndAudit() {
        ApprovalApplicationService.ApprovalView created = create(150_000L);

        assertThat(jdbc.queryForObject("SELECT state FROM operation_approval WHERE id = UNHEX(REPLACE(?, '-', ''))",
                String.class, created.request().id().value())).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject(
                "SELECT required_approvals FROM operation_approval WHERE id = UNHEX(REPLACE(?, '-', ''))",
                Integer.class, created.request().id().value())).isEqualTo(2);
        assertThat(auditCount("APPROVAL_REQUEST")).isEqualTo(1);
    }

    @Test
    @DisplayName("四眼原则与同人一票：自审拒绝、同人重复表决 409、第二人通过后 APPROVED")
    void dualReviewAndSelfApprovalGuard() {
        PublicId approvalId = create(150_000L).request().id();

        assertThatThrownBy(() -> approvals.decide(admin(REQUESTER), approvalId,
                ApprovalRequest.Decision.APPROVE, "自审", "10.0.0.1", "t-1"))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));
        assertThat(decisionCount(approvalId)).isZero();

        approvals.decide(admin(REVIEWER_A), approvalId, ApprovalRequest.Decision.APPROVE, "同意", "10.0.0.2",
                "t-2");
        assertThatThrownBy(() -> approvals.decide(admin(REVIEWER_A), approvalId,
                ApprovalRequest.Decision.APPROVE, "再投一次", "10.0.0.2", "t-3"))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(decisionCount(approvalId)).isEqualTo(1);
        assertThat(stateOf(approvalId)).isEqualTo("PENDING");

        approvals.decide(admin(REVIEWER_B), approvalId, ApprovalRequest.Decision.APPROVE, "复核无误",
                "10.0.0.3", "t-4");
        assertThat(stateOf(approvalId)).isEqualTo("APPROVED");
        assertThat(decisionCount(approvalId)).isEqualTo(2);
        assertThat(auditCount("APPROVAL_APPROVE")).isEqualTo(2);
    }

    @Test
    @DisplayName("执行绑定：金额不符不执行；匹配后单次消费 EXECUTED；再次执行被拒")
    void executionRequiresMatchAndConsumesOnce() {
        PublicId approvalId = create(50_000L).request().id();
        approvals.decide(admin(REVIEWER_A), approvalId, ApprovalRequest.Decision.APPROVE, "同意", "10.0.0.2",
                "t-2");

        AtomicInteger executions = new AtomicInteger();
        assertThatThrownBy(() -> approvals.execute(admin(REVIEWER_A), approvalId,
                requirement(60_000L), () -> {
                    executions.incrementAndGet();
                    return "bad";
                }))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));
        assertThat(executions.get()).isZero();
        assertThat(stateOf(approvalId)).isEqualTo("APPROVED");

        String outcome = approvals.execute(admin(REVIEWER_A), approvalId, requirement(50_000L),
                () -> {
                    executions.incrementAndGet();
                    return "done";
                });
        assertThat(outcome).isEqualTo("done");
        assertThat(stateOf(approvalId)).isEqualTo("EXECUTED");
        assertThat(jdbc.queryForObject(
                "SELECT HEX(executed_by) FROM operation_approval WHERE id = UNHEX(REPLACE(?, '-', ''))",
                String.class, approvalId.value())).isEqualTo(hex(REVIEWER_A));

        assertThatThrownBy(() -> approvals.execute(admin(REVIEWER_A), approvalId, requirement(50_000L),
                () -> {
                    executions.incrementAndGet();
                    return "again";
                }))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));
        assertThat(executions.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("动作失败回滚不烧单：业务动作抛错后审批单仍是 APPROVED，可重试")
    void failedActionDoesNotBurnTheApproval() {
        PublicId approvalId = create(50_000L).request().id();
        approvals.decide(admin(REVIEWER_A), approvalId, ApprovalRequest.Decision.APPROVE, "同意", "10.0.0.2",
                "t-2");

        assertThatThrownBy(() -> approvals.execute(admin(REVIEWER_A), approvalId, requirement(50_000L),
                () -> {
                    throw new IllegalStateException("domain-write-failed");
                })).isInstanceOf(IllegalStateException.class).hasMessageContaining("domain-write-failed");

        assertThat(stateOf(approvalId)).as("动作失败整体回滚，审批单不能被烧掉").isEqualTo("APPROVED");
        assertThat(approvals.execute(admin(REVIEWER_A), approvalId, requirement(50_000L), () -> "retried"))
                .isEqualTo("retried");
        assertThat(stateOf(approvalId)).isEqualTo("EXECUTED");
    }

    @Test
    @DisplayName("并发执行同一审批单：只有一笔消费成功，状态最终 EXECUTED")
    void concurrentExecutionOnlyOneWins() throws Exception {
        PublicId approvalId = create(50_000L).request().id();
        approvals.decide(admin(REVIEWER_A), approvalId, ApprovalRequest.Decision.APPROVE, "同意", "10.0.0.2",
                "t-2");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(2);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger rejections = new AtomicInteger();
        try {
            for (int i = 0; i < 2; i++) {
                pool.submit(() -> {
                    try {
                        start.await();
                        approvals.execute(admin(REVIEWER_A), approvalId, requirement(50_000L), () -> "ok");
                        successes.incrementAndGet();
                    } catch (V2Exception rejected) {
                        rejections.incrementAndGet();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertThat(done.await(15, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }
        assertThat(successes.get()).isEqualTo(1);
        assertThat(rejections.get()).isEqualTo(1);
        assertThat(stateOf(approvalId)).isEqualTo("EXECUTED");
    }

    @Test
    @DisplayName("过期收敛与跨租户隔离：25h 后列表/详情为 EXPIRED；别校读同形 404")
    void expiryAndTenantIsolation() {
        PublicId approvalId = create(50_000L).request().id();
        approvals.decide(admin(REVIEWER_A), approvalId, ApprovalRequest.Decision.APPROVE, "同意", "10.0.0.2",
                "t-2");

        time.advance(Duration.ofHours(25));
        assertThat(approvals.detail(admin(REQUESTER), approvalId).request().state())
                .isEqualTo(ApprovalRequest.State.EXPIRED);
        assertThat(jdbc.queryForObject("SELECT state FROM operation_approval WHERE id = UNHEX(REPLACE(?, '-', ''))",
                String.class, approvalId.value())).isEqualTo("EXPIRED");

        ActiveTenant other = new ActiveTenant(REVIEWER_B, OTHER_TENANT, OTHER_TENANT, ActorRole.SCHOOL_ADMIN,
                1L, Set.of());
        assertThatThrownBy(() -> approvals.detail(other, approvalId))
                .isInstanceOfSatisfying(V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    @DisplayName("概况待办：只数未过期的 PENDING；APPROVED 与过期单都不计入（卡片不得多于列表）")
    void queueOverviewCountsOnlyLivePendingApprovals() {
        PublicId pending = create(50_000L).request().id();
        PublicId approved = create(50_000L).request().id();
        approvals.decide(admin(REVIEWER_A), approved, ApprovalRequest.Decision.APPROVE, "同意", "10.0.0.2",
                "t-2");
        PublicId stale = create(50_000L).request().id();
        java.time.LocalDateTime staleExpiry = java.time.LocalDateTime.ofInstant(T0.minusSeconds(3600),
                java.time.ZoneOffset.UTC);
        jdbc.update("UPDATE operation_approval SET expires_at = ? WHERE id = UNHEX(REPLACE(?, '-', ''))",
                staleExpiry, stale.value());
        assertThat(jdbc.queryForObject(
                "SELECT expires_at FROM operation_approval WHERE id = UNHEX(REPLACE(?, '-', ''))",
                java.time.LocalDateTime.class, stale.value()))
                .as("过期时刻必须先真的落到过去，否则下面那个 1 只是在测一条没改到的行")
                .isBefore(java.time.LocalDateTime.ofInstant(T0, java.time.ZoneOffset.UTC));

        com.feige.v2.platform.port.AdminReadGateway.QueuesOverview overview =
                new com.feige.v2.infrastructure.db.platform.JooqAdminReadGateway(dsl)
                        .queueOverview(com.feige.v2.platform.port.AdminReadGateway.TenantScoped.self(
                                TENANT, REQUESTER), T0);

        assertThat(overview.pendingApprovalCount()).as("只有 " + pending + " 还没过期且待复核")
                .isEqualTo(1);
        assertThat(approvals.pendingCount(admin(REQUESTER))).as("侧栏角标与概况卡片同一口径")
                .isEqualTo(1);
        assertThat(stateOf(pending)).isEqualTo("PENDING");
        assertThat(stateOf(stale)).as("过期的 PENDING 尚未被读路径收敛，但卡片必须先排除")
                .isEqualTo("PENDING");
        assertThat(stateOf(approved)).isEqualTo("APPROVED");
    }

    // ------------------------------------------------------------------ 辅助

    private static ApprovalApplicationService.ApprovalView create(Long amountMinor) {
        return approvals.create(admin(REQUESTER), new ApprovalApplicationService.CreateApprovalCommand(
                "FORCE_REFUND", "secondhand_order", TARGET, amountMinor, "CNY", "买家投诉商品破损"),
                "10.0.0.1", "t-create");
    }

    private static ApprovalApplicationService.ApprovalRequirement requirement(Long amountMinor) {
        return new ApprovalApplicationService.ApprovalRequirement("FORCE_REFUND", "secondhand_order", TARGET,
                amountMinor, "CNY");
    }

    private static ActiveTenant admin(PublicId actor) {
        return new ActiveTenant(actor, TENANT, TENANT, ActorRole.SCHOOL_ADMIN, 1L, Set.of());
    }

    private static String stateOf(PublicId approvalId) {
        return jdbc.queryForObject("SELECT state FROM operation_approval WHERE id = UNHEX(REPLACE(?, '-', ''))",
                String.class, approvalId.value());
    }

    private static int decisionCount(PublicId approvalId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM operation_approval_decision WHERE approval_id = UNHEX(REPLACE(?, '-', ''))",
                Integer.class, approvalId.value());
    }

    private static int auditCount(String action) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM operation_audit WHERE action = ?", Integer.class, action);
    }

    private static String hex(PublicId id) {
        return id.uuid().toString().replace("-", "").toUpperCase(java.util.Locale.ROOT);
    }
}
