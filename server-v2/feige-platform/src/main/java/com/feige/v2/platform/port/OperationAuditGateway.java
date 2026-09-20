package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.Optional;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * {@code operation_audit} 端口（V2，append-only）。
 *
 * <p>列对应：{@code id / tenant_id / actor_id / actor_role / action / target_type / target_id /
 * before_summary_ciphertext / after_summary_ciphertext / reason / approval_ref / trace_id /
 * ip_prefix / occurred_at}。{@code tenant_id} 可空 —— 平台级跨校操作正是以"tenant_id 为空 + 审计行"
 * 表达的，所以跨校读/导出一旦落审计就必须能在本端口查回。
 *
 * <p>IP 只允许 /24 前缀（{@code ip_prefix}），完整 IP 属于 PII 不得进入审计。
 */
public interface OperationAuditGateway {

    void append(OperationAuditEntry entry);

    CursorPage<OperationAuditEntry> listByActor(long tenantId, PublicId actorId, PublicId cursor, int limit,
                                                AuditFilter filter);

    CursorPage<OperationAuditEntry> listPlatformLevel(PublicId cursor, int limit, AuditFilter filter);

    Optional<OperationAuditEntry> findById(PublicId id);

    /**
     * 审计查询的可选过滤条件，三样都必须在 SQL 层生效。
     *
     * <p>契约 {@code GET /api/v2/admin/audit-logs} 声明了 {@code action/from/to} 三个筛选项；
     * 收了参数却不进查询条件，客户端看到的就是"筛过了"其实没有——审计场景里这比报错更糟，
     * 因为一份看起来被过滤的清单会被当成核查依据。
     *
     * @param action 动作码精确匹配（{@code operation_audit.action}）；null/空白 = 不筛
     * @param from   起始时刻（含）；null = 不设下界
     * @param to     结束时刻（不含）；null = 不设上界
     */
    record AuditFilter(String action, Instant from, Instant to) {

        public static final AuditFilter NONE = new AuditFilter(null, null, null);

        public boolean hasAction() {
            return action != null && !action.isBlank();
        }
    }

    /** 审计行；{@code before/after} 已是脱敏摘要文本（实现负责加密封存）。 */
    record OperationAuditEntry(
            PublicId id,
            Long tenantId,
            PublicId actorId,
            ActorRole actorRole,
            String action,
            String targetType,
            PublicId targetId,
            String beforeSummary,
            String afterSummary,
            String reason,
            String approvalRef,
            String traceId,
            String ipPrefix,
            Instant occurredAt) {

        public static OperationAuditEntry of(PublicId id, Long tenantId, PublicId actorId, ActorRole role,
                                             String action, String targetType, PublicId targetId, String reason,
                                             String traceId, String ipPrefix, Instant occurredAt) {
            return new OperationAuditEntry(id, tenantId, actorId, role, action, targetType, targetId,
                    null, null, reason, null, traceId, ipPrefix, occurredAt);
        }

        public OperationAuditEntry withSummaries(String before, String after) {
            return new OperationAuditEntry(id, tenantId, actorId, actorRole, action, targetType, targetId,
                    before, after, reason, approvalRef, traceId, ipPrefix, occurredAt);
        }

        public OperationAuditEntry withApproval(String approval) {
            return new OperationAuditEntry(id, tenantId, actorId, actorRole, action, targetType, targetId,
                    beforeSummary, afterSummary, reason, approval, traceId, ipPrefix, occurredAt);
        }

        public boolean platformLevel() {
            return tenantId == null;
        }
    }
}
