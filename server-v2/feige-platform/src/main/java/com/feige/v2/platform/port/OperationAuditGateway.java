package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * {@code operation_audit} 端口（V2，append-only）。
 *
 * <p>列对应：{@code id / tenant_id / actor_id / actor_role / action / target_type / target_id / outcome /
 * before_summary_ciphertext / after_summary_ciphertext / reason / approval_ref / trace_id /
 * ip_prefix / occurred_at}。{@code tenant_id} 可空 —— 平台级跨校操作正是以"tenant_id 为空 + 审计行"
 * 表达的，所以跨校读/导出一旦落审计就必须能在本端口查回。
 *
 * <p>{@code outcome}（V28）由 {@link OperationAuditEntry#outcome()} 承载，三态这样下发到契约的
 * {@code state}：{@code ALLOWED→APPLIED}、{@code DENIED→DENIED}、列为 NULL（V28 之前写入、结论不可考）
 * {@code →UNKNOWN}。分工要说清：<b>本端口的构造点全是"动作已生效之后"的收据</b>（所以
 * {@link OperationAuditEntry#of} 直接给 {@link Outcome#ALLOWED}），而"门禁把这次动作拒了"是身份侧
 * {@code AuditTrailPort.deny} 写进去的 {@code DENIED} 行——例如管理员 MFA 校验码错误那一发，
 * 库里只有拒绝行、没有本端口的收据行。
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

    /**
     * 按目标查审计行（2026-11-28）：同一块事实（帖子/账号/订单）被谁、何时、以什么理由处置过。
     *
     * <p>与按操作者查的分工："我做过什么"是自查，"这条内容被谁动过"是核查——按 actor 收窄会把
     * 其他管理员的处置行全部藏掉，审核员看到的就是一条没有历史的帖子。可见性与 {@link #listByActor}
     * 同一条规则：只读本租户的行（校级）；平台管理员的可见范围见
     * {@link #listByTargetVisibleToPlatformAdmin}。
     *
     * <p>调用方责任：{@code targetType/targetId} 必须在控制器层过形状校验（targetType 长度上限
     * 与列同宽 32，targetId 必须是合法 UUID），这里不做二次语义校验。
     */
    CursorPage<OperationAuditEntry> listByTarget(long tenantId, String targetType, PublicId targetId,
                                                 PublicId cursor, int limit, AuditFilter filter);

    /** 平台管理员的按目标查：本人租户行 ∪ 平台级行（与 {@link #listVisibleToPlatformAdmin} 同一可见性规则）。 */
    CursorPage<OperationAuditEntry> listByTargetVisibleToPlatformAdmin(long actorTenantId, String targetType,
                                                                      PublicId targetId, PublicId cursor,
                                                                      int limit, AuditFilter filter);

    /**
     * 全局单行配置的变更历史：按动作码（可选目标类型）列出**所有操作者**写下的行。
     *
     * <p>为什么这一条不能复用上面两条：那两个方法都以 {@code actorId} 收窄，用途是"看我自己做过什么"。
     * 全局配置（{@code forum_setting} 单行，无 {@code tenant_id}）需要的恰恰相反——"这一行被谁、
     * 什么时候、从什么改成什么"，漏掉别人的行就等于没有历史。所以这里按动作码取行、不按租户或操作者收窄，
     * <b>可见性责任上移到调用层</b>：只有持有该配置写权限键（{@code forum.settings} = 平台管理员）的路由
     * 才能调用，且查询的动作码是常量、不接受客户端传入，跨校业务数据不会被这条口子读走。
     *
     * <p>不做成通用"任意 action 跨租户查"：那等于把审计表的跨租户读能力交给一个查询参数。
     */
    CursorPage<OperationAuditEntry> listByActionAcrossTenants(String action, String targetType,
                                                             PublicId cursor, int limit);

    Optional<OperationAuditEntry> findById(PublicId id);

    /**
     * 审计查询的可选过滤条件，每一项都必须在 SQL 层生效。
     *
     * <p>契约 {@code GET /api/v2/admin/audit-logs} 声明了 {@code action/from/to/state} 四个筛选项；
     * 收了参数却不进查询条件，客户端看到的就是"筛过了"其实没有——审计场景里这比报错更糟，
     * 因为一份看起来被过滤的清单会被当成核查依据。
     *
     * @param action 动作码精确匹配（{@code operation_audit.action}）；null/空白 = 不筛
     * @param from   起始时刻（含）；null = 不设下界
     * @param to     结束时刻（不含）；null = 不设上界
     * @param states 结论筛选；空集 = 不加这个谓词（**不是**"匹配空集"，也绝不折成"全部"）
     */
    record AuditFilter(String action, Instant from, Instant to, Set<StateFilter> states) {

        public static final AuditFilter NONE = new AuditFilter(null, null, null, Set.of());

        /** 不按结论筛的常用形状。要按结论筛必须走四元构造器——漏传这一格只能是"没这个谓词"。 */
        public AuditFilter(String action, Instant from, Instant to) {
            this(action, from, to, Set.of());
        }

        public AuditFilter {
            states = states == null ? Set.of() : Set.copyOf(states);
        }

        public boolean hasAction() {
            return action != null && !action.isBlank();
        }

        public boolean hasStates() {
            return !states.isEmpty();
        }
    }

    /**
     * 结论筛选的取值域：与下发的 {@code AuditLog.state} 三格同名，各自对应 {@code outcome} 列的一种取值。
     *
     * <p>没有 {@code FAILED}：契约的响应枚举里留着这一格，但本系统今天不会写入它——接受一个
     * 必然查出 0 行的筛选取值，等于替库里没发生过的事出具"查过了"。
     */
    enum StateFilter {
        APPLIED, DENIED, UNKNOWN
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
            Instant occurredAt,
            Outcome outcome) {

        /**
         * 收据式快捷构造：本端口的调用点都在动作生效之后，所以结论固定是 {@link Outcome#ALLOWED}。
         * "被拒"不走这里——那是身份侧 {@code AuditTrailPort.deny} 写的一行 {@code DENIED}。
         */
        public static OperationAuditEntry of(PublicId id, Long tenantId, PublicId actorId, ActorRole role,
                                             String action, String targetType, PublicId targetId, String reason,
                                             String traceId, String ipPrefix, Instant occurredAt) {
            return new OperationAuditEntry(id, tenantId, actorId, role, action, targetType, targetId,
                    null, null, reason, null, traceId, ipPrefix, occurredAt, Outcome.ALLOWED);
        }

        public OperationAuditEntry withSummaries(String before, String after) {
            return new OperationAuditEntry(id, tenantId, actorId, actorRole, action, targetType, targetId,
                    before, after, reason, approvalRef, traceId, ipPrefix, occurredAt, outcome);
        }

        public OperationAuditEntry withApproval(String approval) {
            return new OperationAuditEntry(id, tenantId, actorId, actorRole, action, targetType, targetId,
                    beforeSummary, afterSummary, reason, approval, traceId, ipPrefix, occurredAt, outcome);
        }

        public boolean platformLevel() {
            return tenantId == null;
        }
    }

    /**
     * 门禁对本次动作的结论；落库就是 {@code operation_audit.outcome}（V28）的列值。
     *
     * <p>这里<b>没有</b> "UNKNOWN"：不可考不是一种结论。V28 之前写入的行读回来是 {@code null}，
     * 由下发端显式映射成契约的 {@code state=UNKNOWN}——这样"库里不知道"与"库里知道是放行"
     * 在任何一层都不会混。
     */
    enum Outcome { ALLOWED, DENIED }
}
