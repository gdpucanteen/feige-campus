package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.port.ApprovalRepository;

/**
 * 审批中心用例（V129）：申请、复核、列表/详情，以及"带审批执行强操作"。
 *
 * <p><b>执行绑定为什么在应用层而不是控制器</b>：审批单的校验、消费与业务动作必须同一事务。
 * 控制器若各自复制"读单 → 比字段 → 调领域"这段，迟早有一处漏掉金额比对；这里用一个
 * {@link #execute} 收口，控制器只交"动作码 + 目标 + 金额"三格事实与真正的业务动作。
 *
 * <p><b>单次使用</b>：执行成功后才把 APPROVED 按 CAS 推进到 EXECUTED，全过程与业务动作同事务。
 * 动作抛错 → 回滚，审批单仍是 APPROVED 可重试；两笔并发 → 只有一笔 CAS 成功，另一笔连同
 * 它的业务动作一起回滚。这正是"退款按钮连点两次"不会退两笔的原因之一（另一层是订单状态机）。
 */
public class ApprovalApplicationService {

    private static final Logger log = LoggerFactory.getLogger(ApprovalApplicationService.class);

    private static final int MAX_PAGE_SIZE = 100;
    /**
     * 审批目标只承认订单两表：这是执行侧唯一会来消费审批单的业务面。
     * 控制器枚举之外再收一道，防止别的调用方（定时任务/未来入口）把审批单指向一个永远无法执行的目标。
     */
    private static final java.util.Set<String> TARGET_TYPES = java.util.Set.of("secondhand_order", "errand_order");

    private final ApprovalRepository approvals;
    private final AdminAuditService adminAudit;
    private final UnitOfWork unitOfWork;
    private final TimeProvider time;
    private final ApprovalReminderPort reminders;

    public ApprovalApplicationService(ApprovalRepository approvals, AdminAuditService adminAudit,
                                      UnitOfWork unitOfWork, TimeProvider time,
                                      ApprovalReminderPort reminders) {
        this.approvals = Objects.requireNonNull(approvals, "approvals");
        this.adminAudit = Objects.requireNonNull(adminAudit, "adminAudit");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.time = Objects.requireNonNull(time, "time");
        // 必填而不是可选：允许缺省成一个空实现，等于允许装配时漏挂提醒而没有任何读数。
        this.reminders = Objects.requireNonNull(reminders, "reminders");
    }

    /**
     * 双人复核金额门槛（forum_setting money.dualApprovalThresholdMinor 热读）：缺省走
     * {@link ApprovalRequest#DUAL_APPROVAL_THRESHOLD_MINOR}（¥1000）；分级创建时定格进审批单，
     * 调门槛只对之后创建的单生效，不回改在途单。
     */
    private java.util.function.LongSupplier dualApprovalThresholdMinor =
            () -> ApprovalRequest.DUAL_APPROVAL_THRESHOLD_MINOR;

    /** 门槛注入：生产装配热读 forum_setting；缺省常量档（既有单测行为不变）。 */
    public void setDualApprovalThresholdMinor(java.util.function.LongSupplier dualApprovalThresholdMinor) {
        this.dualApprovalThresholdMinor =
                Objects.requireNonNull(dualApprovalThresholdMinor, "dualApprovalThresholdMinor");
    }

    /**
     * 提醒是旁路：投递失败（收件人解析、渠道、序列化都行）只留一条不含 PII 的 WARN，
     * 绝不让一次已经提交的审批写入反过来变成 500，也不静默吞——否则"提醒没发出去"
     * 在复盘里没有任何痕迹。待复核的真相仍是 {@code countPending} 与侧栏角标。
     */
    private void remindAfterCommit(ApprovalRequest request, ApprovalReminderPort.Reason reason,
                                   List<PublicId> alreadyReviewed) {
        try {
            reminders.notifyReviewers(request, reason, alreadyReviewed);
        } catch (RuntimeException ex) {
            log.warn("审批复核提醒投递失败（旁路已隔离）reason={} tenantId={} approvalId={}",
                    reason, request.tenantId(), request.id(), ex);
        }
    }

    public record CreateApprovalCommand(String action, String targetType, PublicId targetId, Long amountMinor,
                                        String currency, String reason) {
    }

    public record ApprovalView(ApprovalRequest request, List<ApprovalDecision> decisions) {
        public ApprovalView {
            // 审批轨迹是"已发生的事实"，读模型出站即定稿：调用方增删自己的集合不该改到已返回的视图
            // （SpotBugs EI_EXPOSE_REP / EI_EXPOSE_REP2）。
            decisions = List.copyOf(decisions);
        }
    }

    /** 执行强操作时对审批单的硬性要求：三格事实必须与申请逐字一致。 */
    public record ApprovalRequirement(String action, String targetType, PublicId targetId, Long amountMinor,
                                      String currency) {
        public ApprovalRequirement {
            Objects.requireNonNull(action, "action");
            Objects.requireNonNull(targetType, "targetType");
            Objects.requireNonNull(targetId, "targetId");
        }
    }

    public int requiredReviewers(Long amountMinor) {
        return ApprovalRequest.requiredApprovals(amountMinor, dualApprovalThresholdMinor.getAsLong());
    }

    public ApprovalView create(ActiveTenant tenant, CreateApprovalCommand command, String rawIp, String traceId) {
        return create(tenant, command, rawIp, traceId, null);
    }

    public java.util.Optional<ApprovalRepository.ErrandCommitment> errandCommitment(ActiveTenant tenant, PublicId id) {
        return approvals.errandCommitment(tenant.tenantId(), id);
    }

    public ApprovalView create(ActiveTenant tenant, CreateApprovalCommand command, String rawIp, String traceId,
                               ApprovalRepository.ErrandCommitment commitment) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(command, "command");
        if ("errand_order".equals(command.targetType()) != (commitment != null)) {
            throw ErrorCode.CONFLICT.of("跑腿审批必须绑定本次处置影响");
        }
        AdminAuditService.SensitiveAction sensitive = requireApprovalAction(command.action());
        if (command.targetType() == null || !TARGET_TYPES.contains(command.targetType())) {
            throw ErrorCode.VALIDATION_FAILED.of("审批目标类型只支持 " + TARGET_TYPES + "，收到 "
                    + (command.targetType() == null ? "null" : command.targetType()));
        }
        Instant now = time.now();
        ApprovalView created = unitOfWork.inTransaction(() -> {
            ApprovalRequest request = ApprovalRequest.request(PublicId.random(), tenant.tenantId(),
                    sensitive.actionCode(), command.targetType(), command.targetId(),
                    command.amountMinor(), command.currency(), command.reason(),
                    tenant.actorId(), tenant.role().name(), now, dualApprovalThresholdMinor.getAsLong());
            approvals.insert(request);
            if (commitment != null) approvals.insertErrandCommitment(request, commitment);
            adminAudit.record(tenant, AdminAuditService.SensitiveAction.APPROVAL_REQUEST,
                    "operation_approval", request.id(), request.reason(), null, null,
                    summary(request), rawIp, traceId);
            return new ApprovalView(request, List.of());
        });
        // 提交之后才提醒：写在事务里会让"通知落库失败"回滚掉一次合法的审批申请，
        // 而事务里发通知还会让提醒先于提交可见——别的复核人可能收到一条查不到的单。
        unitOfWork.afterCommit(() -> remindAfterCommit(created.request(), ApprovalReminderPort.Reason.ARRIVAL, List.of()));
        return created;
    }

    /** 侧栏角标：只数未过期的 PENDING，与概况卡片的 pendingApprovalCount 同一口径。 */
    public long pendingCount(ActiveTenant tenant) {
        Objects.requireNonNull(tenant, "tenant");
        return approvals.countPending(tenant.tenantId(), time.now());
    }

    public ApprovalView detail(ActiveTenant tenant, PublicId approvalId) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(approvalId, "approvalId");
        return unitOfWork.inTransaction(() -> {
            approvals.expireStale(tenant.tenantId(), time.now());
            ApprovalRequest request = approvals.find(tenant.tenantId(), approvalId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("审批单不存在或不属于当前学校"));
            return new ApprovalView(request, approvals.decisions(tenant.tenantId(), approvalId));
        });
    }

    public CursorPage<ApprovalRequest> page(ActiveTenant tenant, ApprovalRequest.State state, String action,
                                            PublicId targetId, PublicId cursor, int limit) {
        Objects.requireNonNull(tenant, "tenant");
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~" + MAX_PAGE_SIZE);
        }
        return unitOfWork.inTransaction(() -> {
            approvals.expireStale(tenant.tenantId(), time.now());
            return approvals.page(tenant.tenantId(), state, action, targetId, cursor, limit);
        });
    }

    public ApprovalView decide(ActiveTenant tenant, PublicId approvalId, ApprovalRequest.Decision decision,
                               String comment, String rawIp, String traceId) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(approvalId, "approvalId");
        Objects.requireNonNull(decision, "decision");
        Instant now = time.now();
        ApprovalView decided = unitOfWork.inTransaction(() -> {
            ApprovalRequest current = approvals.find(tenant.tenantId(), approvalId)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("审批单不存在或不属于当前学校"));
            ApprovalRequest next = current.decide(decision, tenant.actorId(), now);
            ApprovalDecision row = ApprovalDecision.of(approvalId, tenant.tenantId(), tenant.actorId(),
                    tenant.role().name(), decision, comment, now);
            if (!approvals.appendDecision(row)) {
                throw ErrorCode.CONFLICT.of("你已经复核过这张审批单，请勿重复提交");
            }
            if (!approvals.update(next, current.version(), now)) {
                throw ErrorCode.CONFLICT.of("审批单已被其他复核人更新，请刷新后重试");
            }
            AdminAuditService.SensitiveAction action = decision == ApprovalRequest.Decision.APPROVE
                    ? AdminAuditService.SensitiveAction.APPROVAL_APPROVE
                    : AdminAuditService.SensitiveAction.APPROVAL_REJECT;
            adminAudit.record(tenant, action, "operation_approval", approvalId,
                    row.comment() == null ? "复核通过（审批单 " + approvalId.value() + "）" : row.comment(),
                    null, null,
                    "state=" + next.state() + ";approved=" + next.approvedCount() + "/" + next.requiredApprovals(),
                    rawIp, traceId);
            return new ApprovalView(next, approvals.decisions(tenant.tenantId(), approvalId));
        });
        // 还差一票才提醒：投出首票后单子仍是 PENDING（双人复核门槛见
        // {@code ApprovalRequest.DUAL_APPROVAL_THRESHOLD_MINOR}），第二票只能由另一个人投；
        // 驳回/凑满票都到这里为止，不再催。
        ApprovalRequest after = decided.request();
        if (after.state() == ApprovalRequest.State.PENDING && after.approvedCount() > 0) {
            remindAfterCommit(after, ApprovalReminderPort.Reason.SECOND_VOTE,
                    decided.decisions().stream().map(ApprovalDecision::actorId).toList());
        }
        return decided;
    }

    /**
     * 带审批执行一次业务动作：校验 → 执行业务动作 → 消费审批单，三步同一事务。
     *
     * <p>业务动作内部自己开的工作单元会加入本层事务（{@code JooqUnitOfWork} 的嵌套语义），
     * 因此领域写、审计写与审批单消费要么一起提交，要么一起回滚。
     */
    public <T> T execute(ActiveTenant tenant, PublicId approvalId, ApprovalRequirement requirement,
                         Supplier<T> action) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(approvalId, "approvalId");
        Objects.requireNonNull(requirement, "requirement");
        Objects.requireNonNull(action, "action");
        return unitOfWork.inTransaction(() -> {
            Instant now = time.now();
            ApprovalRequest request = approvals.find(tenant.tenantId(), approvalId)
                    .orElseThrow(() -> ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of(
                            "审批单不存在或不属于当前学校，强操作不得执行"));
            request.requireExecutable(now);
            request.requireMatches(requirement.action(), requirement.targetType(), requirement.targetId(),
                    requirement.amountMinor(), requirement.currency());
            if ("errand_order".equals(requirement.targetType())) {
                throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of(
                        "跑腿审批必须通过绑定原请求与冻结影响的执行入口");
            }
            T result = action.get();
            if (!approvals.markExecuted(request.executed(tenant.actorId(), now), request.version(), now)) {
                throw ErrorCode.CONFLICT.of("审批单已被使用或状态已变化，本次操作已回滚");
            }
            return result;
        });
    }

    /** 原 key 的独立摘要用于跨审批唯一约束；请求指纹同时绑定路由与规范化业务输入。 */
    public record ExecutionIdentity(String keyHash,String fingerprint) {
        public ExecutionIdentity {
            if(keyHash==null || !keyHash.matches("[a-f0-9]{64}") || fingerprint==null || !fingerprint.matches("[a-f0-9]{64}")) {
                throw new IllegalArgumentException("Execution identity requires SHA-256 digests");
            }
        }
    }

    /** 只恢复已提交的原回执；短事务不执行业务，也不要求再次消耗首请求的动态口令。 */
    public <T> java.util.Optional<T> recoverBoundReceipt(ActiveTenant actor, PublicId approvalId,
            ApprovalRequirement requirement,ExecutionIdentity identity,java.util.function.Function<String,T> decode) {
        Objects.requireNonNull(actor,"actor");
        Objects.requireNonNull(approvalId,"approvalId");
        Objects.requireNonNull(requirement,"requirement");
        Objects.requireNonNull(identity,"identity");
        Objects.requireNonNull(decode,"decode");
        return unitOfWork.inTransaction(() -> {
            var request=approvals.findForUpdate(actor.tenantId(),approvalId)
                    .orElseThrow(() -> ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of("审批单不存在或不属于当前学校"));
            request.requireMatches(requirement.action(),requirement.targetType(),requirement.targetId(),
                    requirement.amountMinor(),requirement.currency());
            if(!"errand_order".equals(request.targetType()) || approvals.errandCommitment(actor.tenantId(),approvalId).isEmpty()) {
                throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of("跑腿审批缺少冻结决定");
            }
            return request.state()==ApprovalRequest.State.EXECUTED
                    ? java.util.Optional.of(exactReceipt(actor,approvalId,identity,decode)) : java.util.Optional.empty();
        });
    }

    private <T> T exactReceipt(ActiveTenant actor,PublicId id,ExecutionIdentity identity,java.util.function.Function<String,T> decode) {
        var receipt=approvals.executionReceipt(actor.tenantId(),id)
                .orElseThrow(() -> ErrorCode.CONFLICT.of("原执行回执暂不可恢复"));
        if(!actor.actorId().equals(receipt.actor()) || !identity.fingerprint().equals(receipt.fingerprint()) || !identity.keyHash().equals(receipt.keyHash())) {
            throw ErrorCode.CONFLICT.of("审批单已由其他请求执行");
        }
        return Objects.requireNonNull(decode.apply(receipt.json()),"execution receipt");
    }

    /** All checks, money command registration, audit, consumption and receipt share one transaction. */
    public <T> T executeBound(ActiveTenant actor, PublicId approvalId, ApprovalRequirement requirement,
            ExecutionIdentity identity, Runnable check, Supplier<T> action,
            java.util.function.Function<T,String> encode, java.util.function.Function<String,T> decode) {
        Objects.requireNonNull(actor,"actor");
        Objects.requireNonNull(approvalId,"approvalId");
        Objects.requireNonNull(requirement,"requirement");
        Objects.requireNonNull(identity,"identity");
        Objects.requireNonNull(check,"check");
        Objects.requireNonNull(action,"action");
        Objects.requireNonNull(encode,"encode");
        Objects.requireNonNull(decode,"decode");
        return unitOfWork.inTransaction(() -> {
            var request = approvals.findForUpdate(actor.tenantId(), approvalId)
                    .orElseThrow(() -> ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of("审批单不存在或不属于当前学校"));
            request.requireMatches(requirement.action(), requirement.targetType(), requirement.targetId(),
                    requirement.amountMinor(), requirement.currency());
            if (!"errand_order".equals(request.targetType())
                    || approvals.errandCommitment(actor.tenantId(), approvalId).isEmpty()) {
                throw ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL.of("跑腿审批缺少冻结决定");
            }
            if (request.state() == ApprovalRequest.State.EXECUTED) {
                return exactReceipt(actor,approvalId,identity,decode);
            }
            var now = time.now();
            request.requireExecutable(now);
            check.run();
            T result = action.get();
            approvals.saveExecutionReceipt(actor.tenantId(), approvalId,
                    new ApprovalRepository.ExecutionReceipt(actor.actorId(), identity.keyHash(),identity.fingerprint(), encode.apply(result)));
            if (!approvals.markExecuted(request.executed(actor.actorId(), now), request.version(), now)) {
                throw ErrorCode.CONFLICT.of("审批单已消费，本次处置已回滚");
            }
            return result;
        });
    }

    private static AdminAuditService.SensitiveAction requireApprovalAction(String action) {
        if (action == null || action.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("审批动作码不能为空");
        }
        AdminAuditService.SensitiveAction sensitive;
        try {
            sensitive = AdminAuditService.SensitiveAction.valueOf(action.trim());
        } catch (IllegalArgumentException unknown) {
            throw ErrorCode.VALIDATION_FAILED.of("未知审批动作码: " + action, unknown);
        }
        if (!sensitive.requiresApproval()) {
            throw ErrorCode.VALIDATION_FAILED.of(sensitive.actionCode() + " 不是需要审批的资金类动作，无需申请");
        }
        return sensitive;
    }

    private static String summary(ApprovalRequest request) {
        return "action=" + request.action() + ";target=" + request.targetType() + ":" + request.targetId().value()
                + ";amount=" + (request.amountMinor() == null ? "none" : request.amountMinor() + " " + request.currency())
                + ";required=" + request.requiredApprovals();
    }
}
