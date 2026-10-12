package com.feige.v2.platform.moderation;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.platform.port.ContentReportRepository;
import com.feige.v2.platform.port.DomainEventPublisher;
import com.feige.v2.platform.port.ModerationQueueRepository;
import com.feige.v2.platform.port.OperationAuditGateway;

/**
 * 审核应用服务：机审结论入队、人工决策、状态迁移与结果驱动。
 *
 * <p>规则来源：主执行文档 附录B Task 10 "机审 PASS/REVIEW/BLOCK 决策队列 + 人工审核必须记审核人与时间、
 * 状态迁移非法拒绝"，以及 {@code moderation_queue_item} 表注释。
 *
 * <p>本服务**不做内容可见性判定**，也不改内容表：结论通过 {@link DomainEventPublisher}
 * 以 {@code content.stateChanged} 投递，由内容上下文落地。
 */
public final class ModerationApplicationService {

    /** 升级链上限：一层。超过仍无人处置的条目走运营审计，不允许无限踢皮球。 */
    public static final int MAX_ESCALATIONS = 1;

    private static final List<ActorRole> BLOCK_OVERRIDERS = List.of(ActorRole.SCHOOL_ADMIN, ActorRole.PLATFORM_ADMIN);

    private final ModerationQueueRepository queue;
    private final ContentReportRepository reports;
    private final DomainEventPublisher events;
    private final OperationAuditGateway audit;
    private final TimeProvider time;

    public ModerationApplicationService(ModerationQueueRepository queue,
                                        ContentReportRepository reports,
                                        DomainEventPublisher events,
                                        OperationAuditGateway audit,
                                        TimeProvider time) {
        this.queue = Objects.requireNonNull(queue, "queue");
        this.reports = Objects.requireNonNull(reports, "reports");
        this.events = Objects.requireNonNull(events, "events");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.time = Objects.requireNonNull(time, "time");
    }

    /**
     * 机审结论入队。
     *
     * <p>PASS 直接以系统身份结案（仍留 decided_at 供追溯）；REVIEW/BLOCK 进人工队列。
     *
     * @return 入队/结案的条目；同一目标已有待办项时返回既有项（重复送审不产生第二条）
     */
    public ModerationItem submitMachineDecision(long tenantId, String targetType, PublicId targetId,
                                                String policyCode, ModerationItem.Machine machine) {
        require(tenantId > 0, ErrorCode.VALIDATION_FAILED, "租户缺失");
        require(targetType != null && !targetType.isBlank(), ErrorCode.VALIDATION_FAILED, "审核对象类型缺失");
        require(targetId != null, ErrorCode.VALIDATION_FAILED, "审核对象 ID 缺失");
        require(machine != null, ErrorCode.VALIDATION_FAILED, "机审结论缺失");
        require(policyCode != null && !policyCode.isBlank(), ErrorCode.VALIDATION_FAILED, "命中策略编码缺失");

        if (machine == ModerationItem.Machine.PASS) {
            Optional<ModerationItem> existing = queue.findOpenByTarget(targetType, targetId);
            if (existing.isPresent()) {
                return existing.get();
            }
            ModerationItem passed = ModerationItem.autoApproved(newItemId(), tenantId, targetType, targetId,
                    policyCode, time.now());
            queue.insert(passed);
            return passed;
        }

        Optional<ModerationItem> open = queue.findOpenByTarget(targetType, targetId);
        if (open.isPresent()) {
            return open.get();
        }
        ModerationItem item = ModerationItem.queued(newItemId(), tenantId, targetType, targetId, policyCode,
                machine, time.now());
        queue.insert(item);
        return item;
    }

    /**
     * 人工决策。
     *
     * @param reviewerRole 服务端签发的角色（客户端字段一律不参与判定）
     * @throws com.feige.v2.kernel.error.V2Exception 状态迁移非法 / 权限不足 / 乐观锁冲突
     */
    public ModerationItem decide(ActiveTenant tenant, PublicId itemId, ModerationItem.Human decision,
                                 String reason, ActorRole reviewerRole, long policyVersion) {
        Objects.requireNonNull(tenant, "tenant");
        require(decision != null, ErrorCode.VALIDATION_FAILED, "人工决策缺失");
        require(tenant.actorId() != null, ErrorCode.VALIDATION_FAILED, "审核人身份缺失");
        require(reviewerRole != null && reviewerRole.administrative(), ErrorCode.ACCESS_DENIED,
                "非审核角色不能处置审核队列");
        require(reason != null && reason.length() >= 4, ErrorCode.VALIDATION_FAILED,
                "审核结论必须写明理由（至少 4 字）");

        ModerationItem item = load(tenant, itemId);
        if (!item.open()) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of(
                    "条目 " + itemId + " 已结案（" + item.state() + "），不能重复决策");
        }
        if (item.machineDecision() == ModerationItem.Machine.PASS) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("机审 PASS 的条目不需要人工决策");
        }
        if (!item.requiresHuman()) {
            throw ErrorCode.CONTENT_STATE_TRANSITION_DENIED.of("条目当前不处于可人工处置状态");
        }
        Instant now = time.now();

        if (decision == ModerationItem.Human.ESCALATE) {
            return escalate(tenant, item, reason, reviewerRole, now);
        }
        if (item.machineDecision() == ModerationItem.Machine.BLOCK
                && decision == ModerationItem.Human.APPROVE
                && !BLOCK_OVERRIDERS.contains(reviewerRole)) {
            throw ErrorCode.ACCESS_DENIED.of("机审 BLOCK 的条目只有校级/平台管理员可以放行，当前角色 " + reviewerRole);
        }

        ModerationItem decided = item.decidedBy(tenant.actorId(), decision, reason.trim(), now);
        if (!queue.update(decided, item.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("条目 " + itemId + " 已被其他审核员处置，请重读");
        }
        publishOutcome(decided, reviewerRole, policyVersion);
        audit.append(new OperationAuditGateway.OperationAuditEntry(
                PublicId.random(), decided.tenantId(), tenant.actorId(), reviewerRole,
                moderationAction(decided.decision()).actionCode(), decided.targetType(), decided.targetId(),
                item.state(), decided.state(), decided.reason(), null, null, null, now, OperationAuditGateway.Outcome.ALLOWED));
        if (decision == ModerationItem.Human.REJECT) {
            upholdOpenReports(decided, tenant.actorId(), now);
        }
        return decided;
    }

    private ModerationItem escalate(ActiveTenant tenant, ModerationItem item, String reason,
                                    ActorRole reviewerRole, Instant now) {
        if (item.alreadyEscalated() && MAX_ESCALATIONS <= 1) {
            throw ErrorCode.CONFLICT.of("条目 " + item.id() + " 已升级过一层，必须由本次处置人给出 APPROVE/REJECT");
        }
        if (!BLOCK_OVERRIDERS.contains(reviewerRole) && reviewerRole != ActorRole.MODERATOR) {
            throw ErrorCode.ACCESS_DENIED.of("只有版主及以上可以升级审核条目");
        }
        ModerationItem escalated = item.escalatedBy(tenant.actorId(), "升级: " + reason.trim(), now);
        if (!queue.update(escalated, item.version())) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("条目 " + item.id() + " 已被其他审核员处置，请重读");
        }
        audit.append(new OperationAuditGateway.OperationAuditEntry(
                PublicId.random(), escalated.tenantId(), tenant.actorId(), reviewerRole,
                AdminAuditService.SensitiveAction.MODERATION_ESCALATE.actionCode(), escalated.targetType(),
                escalated.targetId(),
                item.state(), escalated.state(), escalated.reason(), null, null, null, now, OperationAuditGateway.Outcome.ALLOWED));
        return escalated;
    }

    /** 待办队列：REVIEW 优先。 */
    public CursorPage<ModerationItem> pendingQueue(ActiveTenant tenant, ModerationItem.Machine machine,
                                                   PublicId cursor, int limit) {
        Objects.requireNonNull(tenant, "tenant");
        require(limit > 0 && limit <= 200, ErrorCode.VALIDATION_FAILED, "分页大小必须在 1~200");
        return queue.listOpen(tenant.tenantId(), machine, cursor, limit);
    }

    /**
     * 按审核对象类型过滤的待办队列（单域审核台用：媒体审核台只要 {@code MEDIA} 的待办）。
     *
     * <p>与 {@link #pendingQueue} 的分工是"跨域总览"与"单域工作台"：后者若在内存里过滤，
     * 页大小会被其他类型挤占并跳过目标行——过滤必须发生在 SQL（见端口 javadoc）。
     */
    public CursorPage<ModerationItem> pendingQueueOf(ActiveTenant tenant, String targetType,
                                                     ModerationItem.Machine machine, PublicId cursor, int limit) {
        Objects.requireNonNull(tenant, "tenant");
        require(targetType != null && !targetType.isBlank(), ErrorCode.VALIDATION_FAILED, "审核对象类型缺失");
        require(limit > 0 && limit <= 200, ErrorCode.VALIDATION_FAILED, "分页大小必须在 1~200");
        return queue.listOpenByTargetType(tenant.tenantId(), targetType, machine, cursor, limit);
    }

    public Optional<ModerationItem> itemOf(String targetType, PublicId targetId) {
        return queue.findOpenByTarget(targetType, targetId);
    }

    public long openCount(ActiveTenant tenant) {
        Objects.requireNonNull(tenant, "tenant");
        return queue.countOpen(tenant.tenantId());
    }

    private ModerationItem load(ActiveTenant tenant, PublicId itemId) {
        ModerationItem item = queue.findById(itemId)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("审核条目不存在: " + itemId));
        tenant.requireSameTenant(item.tenantId());
        return item;
    }

    private void publishOutcome(ModerationItem item, ActorRole reviewerRole, long policyVersion) {
        ModerationOutcome outcome = ModerationOutcome.of(item, reviewerRole, policyVersion);
        events.publish(DomainEventEnvelope.of(EventKind.CONTENT_STATE_CHANGED,
                PublicId.random().value(), item.targetId().value(), item.tenantId(), time.now(), null, outcome));
        // 被拒绝的内容必须同时被移出索引，否则"审核已拒但搜得到"。
        if (!outcome.approved() && "CONTENT".equals(item.targetType())) {
            events.publish(DomainEventEnvelope.of(EventKind.SEARCH_INDEX_DELETE,
                    PublicId.random().value(), item.targetId().value(), item.tenantId(), time.now(), null,
                    new IndexRemoval(item.targetId().value(), "MODERATION_REJECT")));
        }
    }

    private void upholdOpenReports(ModerationItem decided, PublicId handlerId, Instant now) {
        CursorPage<ContentReportRepository.Report> pending =
                reports.listOpen(decided.tenantId(), decided.targetType(), null, 50);
        for (ContentReportRepository.Report report : pending.items()) {
            if (!report.open() || !report.targetId().equals(decided.targetId())) {
                continue;
            }
            ContentReportRepository.Report upheld = new ContentReportRepository.Report(report.id(),
                    report.tenantId(), report.reporterId(), report.targetType(), report.targetId(),
                    report.reasonCode(), report.detail(), "UPHELD", handlerId, now, report.createdAt(),
                    report.version() + 1);
            reports.update(upheld, report.version());
        }
    }

    private static PublicId newItemId() {
        return PublicId.random();
    }

    private static void require(boolean condition, ErrorCode code, String detail) {
        if (!condition) {
            throw code.of(detail);
        }
    }

    /** {@code search.indexDelete} 负载。 */
    public record IndexRemoval(String contentId, String reason) {
    }

    /**
     * 人工裁决 -> 审计动作码。原先这里是 {@code "MODERATION_" + decision.name()} 拼串，
     * 目录外的码看起来像"有码可查"，实际谁也没登记过；ESCALATE 走 {@code escalate()} 那条分支，
     * 到不了这里，所以那条分支直接响亮失败。
     */
    private static AdminAuditService.SensitiveAction moderationAction(ModerationItem.Human decision) {
        return switch (decision) {
            case APPROVE -> AdminAuditService.SensitiveAction.MODERATION_APPROVE;
            case REJECT -> AdminAuditService.SensitiveAction.MODERATION_REJECT;
            case ESCALATE -> throw ErrorCode.VALIDATION_FAILED.of("ESCALATE 走 MODERATION_ESCALATE 那条登记路径");
        };
    }
}
