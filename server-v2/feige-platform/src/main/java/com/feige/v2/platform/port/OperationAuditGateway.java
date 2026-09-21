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
 * <p>表里还有一列 {@code outcome}（V28：{@code ALLOWED}/{@code DENIED}，NULL = 该列之前的历史行），
 * 本端口<b>不</b>把它读回来：{@code OperationAuditEntry} 没有这一格，读回来无处安放。它的值由实现侧
 * 写常量 {@code ALLOWED}——本端口的调用点全在动作生效之后，门禁拒绝走的是身份侧
 * {@code AuditTrailPort.deny} 那条路。要把这一格交给管理端看，得先扩这条 record（会打断跨模块的构造点）
 * 并同步契约视图，见台账 §49。
 *
 * <p>IP 只允许 /24 前缀（{@code ip_prefix}），完整 IP 属于 PII 不得进入审计。
 */
public interface OperationAuditGateway {

    void append(OperationAuditEntry entry);

    CursorPage<OperationAuditEntry> listByActor(long tenantId, PublicId actorId, PublicId cursor, int limit,
                                                AuditFilter filter);

    /**
     * 平台级管理员的可见集：指定操作者在<b>自己租户</b>里的动作行 ∪ 平台级行（{@code tenant_id IS NULL}）。
     *
     * <p>为什么平台管理员不能直接读" {@code tenant_id IS NULL} 那一行集"：审计行的租户列记的是
     * <b>操作者自己的租户</b>——只有跨校统计这类没有归属学校的动作才记 NULL（见
     * {@code AdminAuditService#record} 的 {@code auditTenantId} 那一行）。平台管理员对某校订单的
     * 强制退款因此落在他自己的租户下，按"平台级行"查他的历史会把每一条资金动作整批漏掉，
     * 而这恰好是"操作审计可追溯"最不该失效的一类。真库用例
     * {@code AdminReadModelIT#platformAdminSeesOwnForcedActionsNotOnlyPlatformLevelRows} 实证过。
     *
     * <p>也<b>不</b>放宽成"平台管理员按 actor 跨所有租户查任意人"：可见集仍只到"本人租户 + 平台级行"。
     * 逐人跨校核查要单独声明路由（并自带一条 {@code CROSS_TENANT_READ} 审计），不是这条查询的能力。
     *
     * <p>本方法取代原先的 {@code listPlatformLevel}（只有 {@code tenant_id IS NULL} 一个谓词）：
     * 那个行集在生产里没有任何正确用法——既没有声明过的路由要"列出所有平台管理员做过的跨校动作"，
     * 它也不带 actor 收窄；留着只会让人以为那是平台管理员的正确查询。真要做全站流水，
     * 连同路由、角色闸与审计一起补，不要复用这个缺口。
     *
     * @param actorId       要查的操作者（契约 {@code actorId} 缺省时由交付层填成调用者本人）
     * @param actorTenantId 调用者自己的租户——只用于收窄，绝不用于"顺便看看别校"
     */
    CursorPage<OperationAuditEntry> listVisibleToPlatformAdmin(PublicId actorId, long actorTenantId,
                                                               PublicId cursor, int limit, AuditFilter filter);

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
