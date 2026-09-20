package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.OperationAuditGateway;

/**
 * 管理动作审计服务（附录B Task 11 "强制退款、放款、余额调整、封禁和认证审核写入审计表并支持查询"）。
 *
 * <p>这些动作的共同点：它们改变或绕过了正常业务流，因此**没有理由就能执行**是不可接受的。
 * 本服务把这条要求变成构造期约束：
 * <ul>
 *   <li>{@link SensitiveAction#requiresApproval()} 的动作必须带 {@code approval_ref}
 *       （审批单/工单号），否则拒绝执行审计登记；</li>
 *   <li>理由非空白，长度下限与服务侧契约同源（{@link #REASON_MINIMUM}），见本类 javadoc 末段；</li>
 *   <li>IP 只登记 /24 前缀（{@code ip_prefix} 列），完整 IP 属 PII；</li>
 *   <li>审计行 append-only：本服务没有 update/delete 方法。</li>
 * </ul>
 *
 * <p><b>一次请求 = 一行审计</b>，包括幂等重放与"结算命令已投递过（NO_OP）"那两次：
 * 审计记的是"某管理员在某时刻对某目标发起了某动作，结局如何"，业务结局写进
 * {@code after_summary}。幂等重放不产生第二份资金事实，但确实是一次真实的按钮操作，
 * 抹掉它等于让重试过的管理员动作查不到痕迹。
 *
 * <p><b>为什么不设"理由至少 8 字"这类长度门槛</b>：交付层的 {@code reason} 由契约
 * （{@code AdminUserActionRequest}/{@code AdminContentModerationRequest}/{@code AdminOrderActionRequest}
 * 的 {@code minLength}）承诺，审计侧要求更多就等于在**动作已经提交之后**才判请求非法——
 * 封禁已经生效、退款已经投递，回执却是 500 且没有审计行，正是本服务要消灭的那一格。
 * 占位理由的真实闸门是 {@code approval_ref}（资金类必填）与身份侧 MFA，不是散文长度；
 * 理由按原文入表，"随便写两个字"本身在审计查询里就是可见证据。
 */
public final class AdminAuditService {

    /** 与契约 {@code reason.minLength} 同源；改一边必须改另一边。 */
    public static final int REASON_MINIMUM = 2;

    /** 动作码上限：契约 {@code action} 查询参数与 {@code operation_audit.action} 列同宽。 */
    public static final int ACTION_MAX_LENGTH = 64;

    /**
     * 敏感动作目录：管理员"代人处置"的那一类动作，取值直接成为 {@code operation_audit.action}。
     *
     * <p>它<b>不是</b>该列的完整值域：另有三个服务在各自的用例里直接 append，写入本目录之外的码
     * （{@code EXPORT_CREATE}、{@code CROSS_TENANT_<动作>}、{@code MODERATION_<裁决>}、
     * {@code ANNOUNCEMENT_*}/{@code AD_SLOT_*}/{@code FEEDBACK_*}）。这些是"业务动作自带留痕"，
     * 不走本类的审批引用/理由门槛。审计查询按 action 筛选时两类都能查到；新增管理员强操作时
     * <b>先在这里登记</b>，别再造一个游离码。
     */
    public enum SensitiveAction {

        /** 管理员强制退款 */
        FORCE_REFUND(true),
        /** 担保资金放款 */
        ESCROW_RELEASE(true),
        /** 人工余额调整 */
        BALANCE_ADJUST(true),
        /** 管理员强制完成订单 */
        ORDER_FORCE_COMPLETE(true),
        /** 管理员强制取消订单 */
        ORDER_FORCE_CANCEL(true),
        /** 管理员关闭未成交订单 */
        ORDER_CLOSE(true),
        /** 账号封禁 */
        ACCOUNT_BAN(false),
        /** 账号解封 */
        ACCOUNT_ENABLE(false),
        /** 学生认证审核（驳回/撤销） */
        VERIFICATION_REVIEW(false),
        /** 认证撤销 */
        VERIFICATION_REVOKE(true),
        /** 内容审核通过 */
        CONTENT_APPROVE(false),
        /** 内容审核驳回 */
        CONTENT_REJECT(false),
        /** 内容置顶 */
        CONTENT_TOP(false),
        /** 内容取消置顶 */
        CONTENT_UNTOP(false),
        /** 内容折叠 */
        CONTENT_FOLD(false),
        /** 内容取消折叠 */
        CONTENT_UNFOLD(false),
        /** 内容强制删除 */
        CONTENT_FORCE_DELETE(false),
        /** 内容恢复可见 */
        CONTENT_RESTORE(false),
        /** 平台级跨校读取 */
        CROSS_TENANT_READ(false);

        private final boolean requiresApproval;

        SensitiveAction(boolean requiresApproval) {
            this.requiresApproval = requiresApproval;
        }

        public boolean requiresApproval() {
            return requiresApproval;
        }

        public String actionCode() {
            return name();
        }
    }

    private final OperationAuditGateway audit;
    private final TimeProvider time;

    public AdminAuditService(OperationAuditGateway audit, TimeProvider time) {
        this.audit = Objects.requireNonNull(audit, "audit");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 登记一次敏感动作；校验不通过直接失败，调用方不得吞掉。 */
    public OperationAuditGateway.OperationAuditEntry record(ActiveTenant tenant, SensitiveAction action,
                                                            String targetType, PublicId targetId, String reason,
                                                            String approvalRef, String beforeSummary,
                                                            String afterSummary, String rawIp, String traceId) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(action, "action");
        require(reason != null && reason.trim().length() >= REASON_MINIMUM, ErrorCode.VALIDATION_FAILED,
                "敏感操作必须写明理由（至少 " + REASON_MINIMUM + " 字）");
        if (action.requiresApproval()) {
            require(approvalRef != null && !approvalRef.isBlank(), ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL,
                    action + " 必须携带审批引用（approval_ref）");
        }
        require(targetType != null && !targetType.isBlank(), ErrorCode.VALIDATION_FAILED, "审计目标类型缺失");
        Instant now = time.now();
        // 平台级动作以 tenant_id = NULL 表达"不属于任何单校"，校级动作强制带本校
        Long auditTenantId = tenant.isPlatformAdmin() && action == SensitiveAction.CROSS_TENANT_READ
                ? null
                : tenant.tenantId();
        OperationAuditGateway.OperationAuditEntry entry = new OperationAuditGateway.OperationAuditEntry(
                PublicId.random(), auditTenantId, tenant.actorId(), tenant.role(), action.actionCode(),
                targetType, targetId, beforeSummary, afterSummary, reason.trim(), approvalRef, traceId,
                ipPrefix(rawIp), now);
        audit.append(entry);
        return entry;
    }

    /**
     * 审计查询：两条分支共用"按操作者收窄"这一条规则。
     *
     * <p>校级管理员 = 本校该操作者的行；平台级管理员 = 本人（或指定操作者）在自己租户里的行
     * ∪ 平台级行（{@code tenant_id IS NULL}）。平台分支原先读的是"只有 {@code tenant_id IS NULL}
     * 的行集"，那样会同时犯两个错：漏掉平台管理员自己做的每一条强操作（那些行记在他的租户下，
     * 不是 NULL），又把 {@code actorId} 参数丢在地上不捡——留空查询本该是"只看本人"，
     * 结果返回的是别的平台管理员的动作，在审计场景里等于把别人的行为算到他头上。
     */
    public CursorPage<OperationAuditGateway.OperationAuditEntry> listForActor(ActiveTenant tenant, PublicId actorId,
                                                                             PublicId cursor, int limit,
                                                                             OperationAuditGateway.AuditFilter filter) {
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(actorId, "actorId");
        requirePaging(limit);
        OperationAuditGateway.AuditFilter effective = requireFilterShape(filter == null
                ? OperationAuditGateway.AuditFilter.NONE : filter);
        if (tenant.isPlatformAdmin()) {
            return audit.listVisibleToPlatformAdmin(actorId, tenant.tenantId(), cursor, limit, effective);
        }
        return audit.listByActor(tenant.tenantId(), actorId, cursor, limit, effective);
    }

    /**
     * 筛选条件本身也要校：动作码按契约上限 64（与 {@code operation_audit.action} 列同宽），
     * 时间窗必须同向——倒挂的窗口返回空页看起来像"这个人没做过任何事"，是最难被发现的错。
     */
    private static OperationAuditGateway.AuditFilter requireFilterShape(OperationAuditGateway.AuditFilter filter) {
        require(!filter.hasAction() || filter.action().trim().length() <= ACTION_MAX_LENGTH,
                ErrorCode.VALIDATION_FAILED, "动作码最长 " + ACTION_MAX_LENGTH + " 字符");
        require(filter.from() == null || filter.to() == null || filter.from().isBefore(filter.to()),
                ErrorCode.VALIDATION_FAILED, "审计时间窗方向倒挂：from 必须早于 to");
        return filter.hasAction() ? new OperationAuditGateway.AuditFilter(filter.action().trim(), filter.from(),
                filter.to()) : filter;
    }

    public Optional<OperationAuditGateway.OperationAuditEntry> entryOf(PublicId entryId) {
        return audit.findById(entryId);
    }

    /**
     * IPv4 归一到 /24 前缀（{@code a.b.c.0/24}）。
     *
     * <p>非法或 IPv6 输入统一记为 {@code unknown}，绝不回退成完整地址 —— 完整 IP 是 PII。
     */
    public static String ipPrefix(String rawIp) {
        if (rawIp == null || rawIp.isBlank()) {
            return null;
        }
        String ip = rawIp.trim();
        int v6 = ip.indexOf('%');
        if (v6 > 0) {
            ip = ip.substring(0, v6);
        }
        if (ip.indexOf(':') >= 0) {
            return "unknown";
        }
        String[] parts = ip.split("\\.");
        if (parts.length != 4) {
            return "unknown";
        }
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) {
                return "unknown";
            }
            for (int i = 0; i < part.length(); i++) {
                if (!Character.isDigit(part.charAt(i))) {
                    return "unknown";
                }
            }
            if (Integer.parseInt(part) > 255) {
                return "unknown";
            }
        }
        return parts[0] + "." + parts[1] + "." + parts[2] + ".0/24";
    }

    private static void requirePaging(int limit) {
        if (limit < 1 || limit > 200) {
            throw ErrorCode.VALIDATION_FAILED.of("分页大小必须在 1~200");
        }
    }

    private static void require(boolean condition, ErrorCode code, String detail) {
        if (!condition) {
            throw code.of(detail);
        }
    }

    /** 供其它服务复用的批量登记（一次动作可能产生多行，例如批量封禁）。 */
    public List<OperationAuditGateway.OperationAuditEntry> recordBatch(ActiveTenant tenant, SensitiveAction action,
                                                                       String targetType,
                                                                       List<PublicId> targetIds, String reason,
                                                                       String approvalRef, String rawIp,
                                                                       String traceId) {
        Objects.requireNonNull(tenant, "tenant");
        require(targetIds != null && !targetIds.isEmpty(), ErrorCode.VALIDATION_FAILED, "批量审计目标为空");
        return targetIds.stream()
                .map(id -> record(tenant, action, targetType, id, reason, approvalRef, null,
                        "batch size=" + targetIds.size(), rawIp, traceId))
                .toList();
    }
}
