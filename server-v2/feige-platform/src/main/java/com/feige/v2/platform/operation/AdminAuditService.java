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
 *   <li>理由不得少于 8 个字符，杜绝"1"、"ok" 这类占位；</li>
 *   <li>IP 只登记 /24 前缀（{@code ip_prefix} 列），完整 IP 属 PII；</li>
 *   <li>审计行 append-only：本服务没有 update/delete 方法。</li>
 * </ul>
 */
public final class AdminAuditService {

    /** 审计动作目录：与 {@code operation_audit.action} 列值域一致。 */
    public enum SensitiveAction {

        /** 管理员强制退款 */
        FORCE_REFUND(true),
        /** 担保资金放款 */
        ESCROW_RELEASE(true),
        /** 人工余额调整 */
        BALANCE_ADJUST(true),
        /** 账号封禁 */
        ACCOUNT_BAN(false),
        /** 学生认证审核（驳回/撤销） */
        VERIFICATION_REVIEW(false),
        /** 认证撤销 */
        VERIFICATION_REVOKE(true),
        /** 内容强制删除 */
        CONTENT_FORCE_DELETE(false),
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
        require(reason != null && reason.trim().length() >= 8, ErrorCode.VALIDATION_FAILED,
                "敏感操作必须写明理由（至少 8 字）");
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

    public CursorPage<OperationAuditGateway.OperationAuditEntry> listForActor(ActiveTenant tenant, PublicId actorId,
                                                                             PublicId cursor, int limit) {
        Objects.requireNonNull(tenant, "tenant");
        requirePaging(limit);
        if (tenant.isPlatformAdmin()) {
            return audit.listPlatformLevel(cursor, limit);
        }
        return audit.listByActor(tenant.tenantId(), actorId, cursor, limit);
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
