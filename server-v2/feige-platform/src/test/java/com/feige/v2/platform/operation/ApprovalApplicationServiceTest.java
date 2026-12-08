package com.feige.v2.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.port.ApprovalRepository;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 审批中心用例：申请 → 单人/双人复核 → 带审批执行 → 单次消费。
 *
 * <p>替身仓储照抄生产仓库的两条裁决（版本 CAS + 状态谓词、同单同人唯一票），
 * 否则"用例全绿但数据库允许同一人投两票"这种替身与生产分叉就永远看不见。
 */
class ApprovalApplicationServiceTest {

    @Test
    void errandCommitmentChangesAreRejectedByVersionOrRevision() {
        var commitment = new com.feige.v2.platform.port.ApprovalRepository.ErrandCommitment(7L, "abc", "{}");
        org.assertj.core.api.Assertions.assertThat(commitment.matches(7L, "abc")).isTrue();
        org.assertj.core.api.Assertions.assertThat(commitment.matches(8L, "abc")).isFalse();
        org.assertj.core.api.Assertions.assertThat(commitment.matches(7L, "def")).isFalse();
    }

    private static final long SCHOOL = 1001L;
    private static final Instant T0 = Instant.parse("2026-10-31T02:00:00Z");
    private static final PublicId REQUESTER = PublicId.random();
    private static final PublicId REVIEWER_A = PublicId.random();
    private static final PublicId REVIEWER_B = PublicId.random();
    private static final PublicId TARGET = PublicId.random();

    private InMemoryApprovals repo;
    private V2PlatformTestFakes.FakeAudit audit;
    private TimeProvider.MutableTimeProvider time;
    private RecordingReminders reminders;
    private ApprovalApplicationService service;

    /** 记录型提醒端口：断言"何时提醒、提醒谁"要有读数，而不是靠真通知服务。 */
    private static final class RecordingReminders implements ApprovalReminderPort {
        private final List<String> calls = new ArrayList<>();
        private RuntimeException failure;

        @Override
        public void notifyReviewers(ApprovalRequest request, Reason reason, List<PublicId> alreadyReviewed) {
            calls.add(reason + "|" + request.id().value() + "|" + request.approvedCount() + "/"
                    + request.requiredApprovals() + "|" + alreadyReviewed.size());
            if (failure != null) {
                throw failure;
            }
        }
    }

    @BeforeEach
    void setUp() {
        repo = new InMemoryApprovals();
        audit = new V2PlatformTestFakes.FakeAudit();
        time = TimeProvider.mutable(T0);
        reminders = new RecordingReminders();
        service = new ApprovalApplicationService(repo, new AdminAuditService(audit, time),
                UnitOfWork.passthrough(), time, reminders);
    }

    @Test
    @DisplayName("申请：按金额分级、落审批行与 APPROVAL_REQUEST 审计，响应含四眼所需事实")
    void createTieredApprovalAndAudit() {
        ApprovalApplicationService.ApprovalView low = service.create(admin(REQUESTER),
                command("FORCE_REFUND", TARGET, 50_000L, "CNY", "买家投诉商品破损"), "10.1.2.3", "trace-1");
        assertThat(low.request().requiredApprovals()).isEqualTo(1);
        assertThat(low.request().state()).isEqualTo(ApprovalRequest.State.PENDING);
        assertThat(low.request().requestedBy()).isEqualTo(REQUESTER);
        assertThat(repo.rows).hasSize(1);
        assertThat(audit.withAction("APPROVAL_REQUEST")).hasSize(1);

        ApprovalApplicationService.ApprovalView high = service.create(admin(REQUESTER),
                command("FORCE_REFUND", TARGET, 100_000L, "CNY", "大额退款双人复核"), "10.1.2.3", "trace-2");
        assertThat(high.request().requiredApprovals()).isEqualTo(2);

        assertThatThrownBy(() -> service.create(admin(REQUESTER),
                command("ACCOUNT_BAN", TARGET, null, null, "不需要审批的动作"), "10.1.2.3", "trace-3"))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));

        // 目标类型只承认订单两表：域外目标建出来的单永远无法被执行侧消费。
        assertThatThrownBy(() -> service.create(admin(REQUESTER),
                new ApprovalApplicationService.CreateApprovalCommand("FORCE_REFUND", "content", TARGET,
                        50_000L, "CNY", "目标类型非法"), "10.1.2.3", "trace-4"))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThat(repo.rows).hasSize(2);
    }

    @Test
    @DisplayName("四眼原则：申请人复核自己的单被拒，且不落表决行、不推进状态")
    void requesterCannotReviewOwnRequest() {
        ApprovalApplicationService.ApprovalView created = service.create(admin(REQUESTER),
                command("FORCE_REFUND", TARGET, 50_000L, "CNY", "自审必须失败"), "10.1.2.3", "trace-1");
        assertThatThrownBy(() -> service.decide(admin(REQUESTER), created.request().id(),
                ApprovalRequest.Decision.APPROVE, "自己批自己", "10.1.2.3", "trace-2"))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));
        assertThat(repo.decisions).isEmpty();
        assertThat(repo.rows.get(created.request().id()).state()).isEqualTo(ApprovalRequest.State.PENDING);
    }

    @Test
    @DisplayName("审批到达提醒：申请提交后一发 ARRIVAL；提醒投递失败不改写审批结果")
    void arrivalReminderFiresOnceAndIsBypassIsolated() {
        service.create(admin(REQUESTER), command("FORCE_REFUND", TARGET, 50_000L, "CNY", "买家投诉"),
                "10.1.2.3", "trace-1");
        assertThat(reminders.calls).hasSize(1);
        assertThat(reminders.calls.get(0)).startsWith("ARRIVAL|").endsWith("|0/1|0");

        // 旁路语义：通知实现炸了也不能把一次已经提交的审批变成 500，更不能回滚。
        reminders.failure = new IllegalStateException("通知服务不可用");
        ApprovalApplicationService.ApprovalView second = service.create(admin(REQUESTER),
                command("FORCE_REFUND", TARGET, 60_000L, "CNY", "第二张单"), "10.1.2.3", "trace-2");
        assertThat(repo.rows).hasSize(2);
        assertThat(repo.rows.get(second.request().id()).state()).isEqualTo(ApprovalRequest.State.PENDING);
        assertThat(reminders.calls).hasSize(2);
    }

    @Test
    @DisplayName("提醒只在提交之后发：申请被服务端拒绝时一条都不发（不发查不到的单）")
    void noReminderWhenCreateIsRejected() {
        // 动作码不在敏感动作登记表里 ⇒ requireApprovalAction 先拒（command() 固定 targetType，
        // 拿"目标类型不在白名单"做非法输入是打不中的：那一格根本不会被这条用例触到）
        assertThatThrownBy(() -> service.create(admin(REQUESTER),
                command("NOT_AN_APPROVAL_ACTION", TARGET, 50_000L, "CNY", "不该被受理"), "10.1.2.3", "trace-1"))
                .isInstanceOf(com.feige.v2.kernel.error.V2Exception.class);
        assertThat(repo.rows).isEmpty();
        assertThat(reminders.calls).isEmpty();
    }

    @Test
    @DisplayName("双人复核首票催 SECOND_VOTE 并排除已投票人；单票通过或驳回都不再催")
    void secondVoteReminderOnlyWhileStillPending() {
        ApprovalApplicationService.ApprovalView dual = service.create(admin(REQUESTER),
                command("FORCE_REFUND", TARGET, 150_000L, "CNY", "大额退款"), "10.1.2.3", "trace-1");
        PublicId approvalId = dual.request().id();

        service.decide(admin(REVIEWER_A), approvalId, ApprovalRequest.Decision.APPROVE, "同意", "10.1.2.4",
                "trace-2");
        // 尾格 = 已投票人数量：首票人刚投完，不该再被催一遍"还差一票"
        assertThat(reminders.calls.get(reminders.calls.size() - 1))
                .startsWith("SECOND_VOTE|").endsWith("|1/2|1");

        service.decide(admin(REVIEWER_B), approvalId, ApprovalRequest.Decision.APPROVE, "复核无误",
                "10.1.2.5", "trace-3");
        // 凑满票后状态离开 PENDING：不再多发一发（这格红就红在多发）
        assertThat(reminders.calls).hasSize(2);

        int before = reminders.calls.size();
        ApprovalApplicationService.ApprovalView single = service.create(admin(REQUESTER),
                command("FORCE_REFUND", TARGET, 50_000L, "CNY", "小额一票即可"), "10.1.2.6", "trace-4");
        service.decide(admin(REVIEWER_A), single.request().id(), ApprovalRequest.Decision.APPROVE, "同意",
                "10.1.2.6", "trace-5");
        assertThat(reminders.calls).hasSize(before + 1);
        assertThat(reminders.calls.get(before)).startsWith("ARRIVAL|").endsWith("|0/1|0");

        // 驳回同样不催：状态已终结，只应有"到达"那一发
        int beforeReject = reminders.calls.size();
        ApprovalApplicationService.ApprovalView doomed = service.create(admin(REQUESTER),
                command("FORCE_REFUND", TARGET, 150_000L, "CNY", "证据不足"), "10.1.2.7", "trace-6");
        service.decide(admin(REVIEWER_A), doomed.request().id(), ApprovalRequest.Decision.REJECT, "证据不足",
                "10.1.2.7", "trace-7");
        assertThat(reminders.calls).hasSize(beforeReject + 1);
        assertThat(reminders.calls.get(beforeReject)).startsWith("ARRIVAL|").endsWith("|0/2|0");
    }

    void dualApprovalThenSingleExecution() {
        ApprovalApplicationService.ApprovalView created = service.create(admin(REQUESTER),
                command("FORCE_REFUND", TARGET, 150_000L, "CNY", "大额退款需双人复核"), "10.1.2.3", "trace-1");
        PublicId approvalId = created.request().id();

        ApprovalApplicationService.ApprovalView first = service.decide(admin(REVIEWER_A), approvalId,
                ApprovalRequest.Decision.APPROVE, "同意退款", "10.1.2.4", "trace-2");
        assertThat(first.request().state()).isEqualTo(ApprovalRequest.State.PENDING);

        assertThatThrownBy(() -> service.decide(admin(REVIEWER_A), approvalId,
                ApprovalRequest.Decision.APPROVE, "再投一次", "10.1.2.4", "trace-3"))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));

        ApprovalApplicationService.ApprovalView second = service.decide(admin(REVIEWER_B), approvalId,
                ApprovalRequest.Decision.APPROVE, "复核无误", "10.1.2.5", "trace-4");
        assertThat(second.request().state()).isEqualTo(ApprovalRequest.State.APPROVED);

        ApprovalApplicationService.ApprovalRequirement requirement = new ApprovalApplicationService
                .ApprovalRequirement("FORCE_REFUND", "secondhand_order", TARGET, 150_000L, "CNY");
        int[] executions = {0};
        String result = service.execute(admin(REVIEWER_A), approvalId, requirement, () -> {
            executions[0] += 1;
            return "refunded";
        });
        assertThat(result).isEqualTo("refunded");
        assertThat(executions[0]).isEqualTo(1);
        assertThat(repo.rows.get(approvalId).state()).isEqualTo(ApprovalRequest.State.EXECUTED);

        assertThatThrownBy(() -> service.execute(admin(REVIEWER_A), approvalId, requirement, () -> {
            executions[0] += 1;
            return "again";
        }))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));
        assertThat(executions[0]).isEqualTo(1);
    }

    @Test
    @DisplayName("执行绑定：金额/目标/动作任一不符即拒绝，业务动作不执行、审批单仍可用")
    void mismatchedExecutionDoesNotConsumeApproval() {
        ApprovalApplicationService.ApprovalView created = service.create(admin(REQUESTER),
                command("FORCE_REFUND", TARGET, 50_000L, "CNY", "金额绑定测试"), "10.1.2.3", "trace-1");
        PublicId approvalId = created.request().id();
        service.decide(admin(REVIEWER_A), approvalId, ApprovalRequest.Decision.APPROVE, "同意", "10.1.2.4",
                "trace-2");

        int[] executions = {0};
        assertThatThrownBy(() -> service.execute(admin(REVIEWER_A), approvalId,
                new ApprovalApplicationService.ApprovalRequirement("FORCE_REFUND", "secondhand_order", TARGET,
                        60_000L, "CNY"), () -> {
                    executions[0] += 1;
                    return "should-not-run";
                }))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));
        assertThat(executions[0]).isZero();
        assertThat(repo.rows.get(approvalId).state()).isEqualTo(ApprovalRequest.State.APPROVED);
    }

    @Test
    @DisplayName("驳回终结后不可执行；跨租户读取同形 404，不泄露别校审批单")
    void rejectionAndTenantIsolation() {
        ApprovalApplicationService.ApprovalView created = service.create(admin(REQUESTER),
                command("ORDER_FORCE_CANCEL", TARGET, null, null, "驳回测试"), "10.1.2.3", "trace-1");
        PublicId approvalId = created.request().id();
        ApprovalApplicationService.ApprovalView rejected = service.decide(admin(REVIEWER_A), approvalId,
                ApprovalRequest.Decision.REJECT, "证据不足，暂不取消", "10.1.2.4", "trace-2");
        assertThat(rejected.request().state()).isEqualTo(ApprovalRequest.State.REJECTED);

        assertThatThrownBy(() -> service.execute(admin(REVIEWER_A), approvalId,
                new ApprovalApplicationService.ApprovalRequirement("ORDER_FORCE_CANCEL", "secondhand_order",
                        TARGET, null, null), () -> "nope"))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));

        ActiveTenant otherSchoolAdmin = new ActiveTenant(REVIEWER_B, 2002L, 2002L, ActorRole.SCHOOL_ADMIN,
                1L, Set.of());
        assertThatThrownBy(() -> service.detail(otherSchoolAdmin, approvalId))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    @DisplayName("过期：24h 后列表与详情都显示 EXPIRED，执行被拒")
    void expiredApprovalIsNotExecutable() {
        ApprovalApplicationService.ApprovalView created = service.create(admin(REQUESTER),
                command("FORCE_REFUND", TARGET, 50_000L, "CNY", "过期测试"), "10.1.2.3", "trace-1");
        PublicId approvalId = created.request().id();
        service.decide(admin(REVIEWER_A), approvalId, ApprovalRequest.Decision.APPROVE, "同意", "10.1.2.4",
                "trace-2");

        time.advance(Duration.ofHours(25));
        ApprovalApplicationService.ApprovalView detail = service.detail(admin(REQUESTER), approvalId);
        assertThat(detail.request().state()).isEqualTo(ApprovalRequest.State.EXPIRED);
        assertThat(service.page(admin(REQUESTER), ApprovalRequest.State.EXPIRED, null, null, null, 20)
                .items()).extracting(ApprovalRequest::id).contains(approvalId);

        assertThatThrownBy(() -> service.execute(admin(REVIEWER_A), approvalId,
                new ApprovalApplicationService.ApprovalRequirement("FORCE_REFUND", "secondhand_order", TARGET,
                        50_000L, "CNY"), () -> "late"))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    void legacyExecutionCannotBypassFrozenErrandDecision() {
        var created = service.create(admin(REQUESTER), new ApprovalApplicationService.CreateApprovalCommand(
                "ORDER_FORCE_CANCEL", "errand_order", TARGET, null, null, "冻结跑腿取消"), "127.0.0.1", "create",
                new ApprovalRepository.ErrandCommitment(1,"frozen","{}"));
        var id = created.request().id();
        service.decide(admin(REVIEWER_A),id,ApprovalRequest.Decision.APPROVE,"复核通过","127.0.0.1","review");
        int[] called = {0};
        assertThatThrownBy(() -> service.execute(admin(REVIEWER_A),id,
                new ApprovalApplicationService.ApprovalRequirement("ORDER_FORCE_CANCEL","errand_order",TARGET,null,null),
                () -> { called[0]++; return "bypass"; }))
                .isInstanceOfSatisfying(com.feige.v2.kernel.error.V2Exception.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL));
        assertThat(called[0]).isZero();
        assertThat(repo.rows.get(id).state()).isEqualTo(ApprovalRequest.State.APPROVED);
    }

    // ------------------------------------------------------------------ 替身与工厂

    private static ActiveTenant admin(PublicId actor) {
        return new ActiveTenant(actor, SCHOOL, SCHOOL, ActorRole.SCHOOL_ADMIN, 1L, Set.of());
    }

    private static ApprovalApplicationService.CreateApprovalCommand command(String action, PublicId target,
                                                                            Long amountMinor, String currency,
                                                                            String reason) {
        return new ApprovalApplicationService.CreateApprovalCommand(action, "secondhand_order", target,
                amountMinor, currency, reason);
    }

    /** 与生产仓库同语义的内存替身：版本 CAS + 状态谓词 + 同单同人唯一票。 */
    private static final class InMemoryApprovals implements ApprovalRepository {

        private final Map<PublicId, ApprovalRequest> rows = new LinkedHashMap<>();
        private final List<ApprovalDecision> decisions = new ArrayList<>();
        private final Map<PublicId, ErrandCommitment> commitments = new LinkedHashMap<>();
        @Override public void insertErrandCommitment(ApprovalRequest request, ErrandCommitment commitment) {
            commitments.put(request.id(),commitment);
        }
        @Override public Optional<ErrandCommitment> errandCommitment(long tenant, PublicId id) {
            return find(tenant,id).isPresent() ? Optional.ofNullable(commitments.get(id)) : Optional.empty();
        }

        @Override
        public Optional<ApprovalRequest> find(long tenantId, PublicId approvalId) {
            ApprovalRequest row = rows.get(approvalId);
            return row != null && row.tenantId() == tenantId ? Optional.of(row) : Optional.empty();
        }

        @Override
        public void insert(ApprovalRequest request) {
            rows.put(request.id(), request);
        }

        @Override
        public boolean update(ApprovalRequest request, long expectedVersion, Instant now) {
            ApprovalRequest current = rows.get(request.id());
            if (current == null || current.version() != expectedVersion
                    || current.state() != ApprovalRequest.State.PENDING) {
                return false;
            }
            rows.put(request.id(), request);
            return true;
        }

        @Override
        public boolean appendDecision(ApprovalDecision decision) {
            boolean exists = decisions.stream().anyMatch(row -> row.approvalId().equals(decision.approvalId())
                    && row.actorId().equals(decision.actorId()));
            if (exists) {
                return false;
            }
            decisions.add(decision);
            return true;
        }

        @Override
        public List<ApprovalDecision> decisions(long tenantId, PublicId approvalId) {
            return decisions.stream()
                    .filter(row -> row.tenantId() == tenantId && row.approvalId().equals(approvalId))
                    .sorted(Comparator.comparing(ApprovalDecision::decidedAt).thenComparing(row -> row.id().uuid()))
                    .toList();
        }

        @Override
        public CursorPage<ApprovalRequest> page(long tenantId, ApprovalRequest.State state, String action,
                                                PublicId targetId, PublicId cursor, int limit) {
            List<ApprovalRequest> fetched = rows.values().stream()
                    .filter(row -> row.tenantId() == tenantId)
                    .filter(row -> state == null || row.state() == state)
                    .filter(row -> action == null || action.isBlank() || row.action().equals(action))
                    .filter(row -> targetId == null || row.targetId().equals(targetId))
                    .filter(row -> cursor == null || row.id().uuid().compareTo(cursor.uuid()) < 0)
                    .sorted(Comparator.comparing((ApprovalRequest row) -> row.id().uuid()).reversed())
                    .limit(limit + 1L)
                    .toList();
            boolean hasMore = fetched.size() > limit;
            List<ApprovalRequest> items = hasMore ? List.copyOf(fetched.subList(0, limit)) : List.copyOf(fetched);
            String next = hasMore ? items.get(items.size() - 1).id().value() : null;
            return new CursorPage<>(items, next, hasMore);
        }

        @Override
        public int expireStale(long tenantId, Instant now) {
            int changed = 0;
            for (Map.Entry<PublicId, ApprovalRequest> entry : rows.entrySet()) {
                ApprovalRequest row = entry.getValue();
                if (row.tenantId() == tenantId && row.expired(now)) {
                    entry.setValue(row.expire(now));
                    changed += 1;
                }
            }
            return changed;
        }

        @Override
        public boolean markExecuted(ApprovalRequest executed, long expectedVersion, Instant now) {
            ApprovalRequest current = rows.get(executed.id());
            if (current == null || current.version() != expectedVersion
                    || current.state() != ApprovalRequest.State.APPROVED) {
                return false;
            }
            rows.put(executed.id(), executed);
            return true;
        }

        @Override
        public long countPending(long tenantId, Instant now) {
            return rows.values().stream()
                    .filter(row -> row.tenantId() == tenantId
                            && row.state() == ApprovalRequest.State.PENDING
                            && now.isBefore(row.expiresAt()))
                    .count();
        }
    }
}
