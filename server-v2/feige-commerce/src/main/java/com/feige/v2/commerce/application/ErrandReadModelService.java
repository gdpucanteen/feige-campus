package com.feige.v2.commerce.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.errand.ErrandAutoCompletionBlockReason;
import com.feige.v2.commerce.domain.errand.ErrandCloseKind;
import com.feige.v2.commerce.domain.errand.ErrandCompletionMethod;
import com.feige.v2.commerce.domain.errand.ErrandEvidenceStage;
import com.feige.v2.commerce.domain.errand.ErrandFulfillmentPolicy;
import com.feige.v2.commerce.domain.errand.ErrandLocationStatus;
import com.feige.v2.commerce.domain.errand.ErrandOrder;
import com.feige.v2.commerce.domain.errand.ErrandOrderState;
import com.feige.v2.commerce.domain.errand.ErrandRiskLevel;
import com.feige.v2.commerce.domain.errand.ErrandSlaLayer;
import com.feige.v2.commerce.domain.errand.ErrandSlaTaskKind;
import com.feige.v2.commerce.domain.errand.RiderProfile;
import com.feige.v2.commerce.domain.errand.RiderQualification;
import com.feige.v2.commerce.domain.errand.RiderEligibility;
import com.feige.v2.commerce.domain.errand.RiderServiceDay;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.OrderTimeoutPolicy;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.StateMove;
import com.feige.v2.commerce.domain.support.Supervision;
import com.feige.v2.commerce.port.AuditTrailPort;
import com.feige.v2.commerce.port.DomainEventPublisher;
import com.feige.v2.commerce.port.ErrandDisputeRepository;
import com.feige.v2.commerce.port.ErrandLocationRepository;
import com.feige.v2.commerce.port.ErrandOrderRepository;
import com.feige.v2.commerce.port.ErrandPhoneWindowRepository;
import com.feige.v2.commerce.port.ErrandReceiptCodeRepository;
import com.feige.v2.commerce.port.IdempotentCommandRepository;
import com.feige.v2.commerce.port.NotificationPort;
import com.feige.v2.commerce.port.OrderNumberGenerator;
import com.feige.v2.commerce.port.PaymentQueryPort;
import com.feige.v2.commerce.port.RiderEligibilityPort;
import com.feige.v2.commerce.port.RiderProfileRepository;
import com.feige.v2.commerce.port.SettlementCommandPort;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.money.SettlementCommand;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;

import static com.feige.v2.commerce.application.ErrandApplicationService.*;

/**
 * 跑腿应用服务「readmodel」簇（R-14 拆分，行为不变）。
 * <p>非 Spring Bean：由 {@link ErrandApplicationService} 构造器内部装配；
 * 事务/幂等/状态机/事件/异常码与拆分前逐字一致，公开方法由门面同名委托。
 */
final class ErrandReadModelService extends ErrandServiceSupport {

    private final ErrandApplicationService owner;

    ErrandReadModelService(ErrandApplicationService owner) {
        super(owner);
        this.owner = owner;
    }


    // ------------------------------------------------------------------ 只读用例

    /** 管理端工作台状态计数：只读快照，不锁定后续状态变化。 */
    public java.util.Map<com.feige.v2.commerce.domain.errand.ErrandOrderState, Integer> countsByStates(
            long tenantId, java.util.Set<com.feige.v2.commerce.domain.errand.ErrandOrderState> states) {
        return orders.countByStates(tenantId, states);
    }

    /** 参与方读取单个订单（发布者/骑手本人；管理员也可读）。跨校/非参与方一律拒绝。 */
    public ErrandOrder findForParticipant(long tenantId, PublicId orderId, ActiveTenant viewer) {
        ErrandOrder order = load(tenantId, orderId);
        boolean participant = order.publisherId().equals(viewer.actorId())
                || (order.riderId() != null && order.riderId().equals(viewer.actorId()));
        Invariant.check(participant || viewer.role().administrative(), ErrorCode.ACCESS_DENIED,
                "只有订单参与方可以读取该订单");
        return order;
    }


    // ------------------------------------------------------------------ 后台工作台（V4 读用例）

    /**
     * 后台跑腿订单筛选列表：租户谓词由仓储兑现（平台管理员也不跨校——本轮口径）；词表外的
     * 取值由交付层先拒，这里只透传。读用例不进事务。
     */
    public CursorPage<ErrandOrder> adminPage(long tenantId, AdminListFilter filter, String cursor, int limit) {
        Objects.requireNonNull(filter, "filter");
        return orders.findAdminPage(tenantId, filter.toPort(), cursor, ListErrands.pageSize(limit));
    }


    /**
     * 管理端用户行为时间线的跑腿面（契约 {@code adminUserTimeline}）：按当事人双视角
     * （发布者/骑手）原生读，游标与翻页收进仓储；limit 由调用方先行收口，读用例不进事务。
     */
    public CursorPage<ErrandOrder> adminUserTimeline(long tenantId, PublicId userId, String cursor, int limit) {
        return orders.findAdminTimelinePage(tenantId, Objects.requireNonNull(userId, "userId"), cursor, limit);
    }


    /**
     * 管理端骑手列表（{@code GET /api/v2/admin/errand/riders}）：租户谓词与派生态过滤收进仓储，
     * keyset 游标由仓储翻译。展示半区（句柄/脱敏号/余额）由交付层按行组装——
     * 本用例只产出 commerce 域 own 的事实（骑手档案行）。查看单个用户的完整跑腿档案
     * （含计数与最近订单）仍走 {@link #userProfile}，那里才有查看即审计。
     */
    public CursorPage<RiderProfile> ridersForAdmin(long tenantId, RiderProfile.State state, String cursor, int limit) {
        return riderProfiles.findAdminPage(tenantId, state, time.now(), cursor, ListErrands.pageSize(limit));
    }


    /** 后台救援队列：本校存在持久风险或 OPEN 跟进任务的订单，按自动完结截止升序（NULL 最后）。 */
    public CursorPage<ErrandOrder> rescueQueue(long tenantId, String blockReason, String cursor, int limit) {
        return rescueQueue(tenantId, blockReason, cursor, limit, time.now());
    }

    public CursorPage<ErrandOrder> rescueQueue(long tenantId, String blockReason, String cursor, int limit, Instant now) {
        return orders.findRescueQueue(tenantId, blockReason, cursor, ListErrands.pageSize(limit),
                now, policy.settlementRetryDelay());
    }


    /** 后台单单详情的行事实：租户谓词下读取，不存在与别校的订单一律 RESOURCE_NOT_FOUND。 */
    public ErrandOrder orderForAdmin(long tenantId, PublicId orderId) {
        return load(tenantId, orderId);
    }


    /** 争议明细：两个 kind 里取存在的那个；无明细行回 empty（交付层按订单镜像 NONE 下发）。 */
    public Optional<AdminDisputeDetail> adminDispute(long tenantId, PublicId orderId) {
        return disputes.findDetail(tenantId, orderId, DISPUTE_KIND_AWAITING_CONFIRMATION)
                .or(() -> disputes.findDetail(tenantId, orderId, DISPUTE_KIND_POST_SALE))
                .map(detail -> new AdminDisputeDetail(detail.kind(), detail.dispute(), detail.resolvedBy()));
    }


    /** 手机号展示窗口事实（可见截止与隐藏原因），无窗口行回 empty。 */
    public Optional<PhoneWindowView> phoneWindow(long tenantId, PublicId orderId) {
        return phoneWindows.find(tenantId, orderId)
                .map(window -> new PhoneWindowView(window.visibleUntil(), window.hiddenReason()));
    }


    /** 收货码计数事实：哈希/盐版本/展示密文在投影上不存在，交付层想泄漏也拿不到。 */
    public Optional<ErrandReceiptCodeService.ReceiptStatus> receiptStatus(long tenantId, PublicId orderId) {
        return receiptCodes.statusForAdmin(tenantId, orderId);
    }


    // ------------------------------------------------------------------ 用户档案投影（E09 读用例）

    /**
     * 管理员查看用户的跑腿档案聚合投影：骑手档案切片 + 五项订单计数 + 最近参与的订单。
     * 调用方（交付层）负责 capability、理由与 {@code operation_audit} 一行；本用例只负责把
     * 租户谓词收进每一次仓储读取。真实手机号不经此投影（联系方式半区走
     * {@link ErrandContactService#profileContact}，那里只有脱敏号与绑定事实）。
     *
     * <p>账号是否存在于身份上下文本用例不判定：档案投影对不存在的账号就是全零事实
     * （这也是刻意的——不为管理员查询提供"账号存在性"的探测口）。
     */
    public ErrandUserProfile userProfile(long tenantId, PublicId userId) {
        Objects.requireNonNull(userId, "userId");
        RiderProfile profile = riderProfiles.findByRider(tenantId, userId).orElse(null);
        RiderSummary rider = profile == null ? null : new RiderSummary(profile.stateAt(time.now()),
                profile.qualification().level(), profile.qualification().suspendedUntil());
        return new ErrandUserProfile(userId, rider,
                new UserErrandStats(
                        orders.countByParty(tenantId, userId, ErrandOrderRepository.PartyRole.PUBLISHER),
                        orders.countByParty(tenantId, userId, ErrandOrderRepository.PartyRole.RIDER),
                        orders.countCompletedByParty(tenantId, userId,
                                ErrandOrderRepository.PartyRole.PUBLISHER),
                        orders.countCompletedByParty(tenantId, userId,
                                ErrandOrderRepository.PartyRole.RIDER),
                        disputes.countOpenedBy(tenantId, userId)),
                orders.findRecentByParty(tenantId, userId, RECENT_ORDER_LIMIT));
    }



    /** {@code GET /errand/orders}：我发布的 / 我接的（V4 状态为单值词表，支持服务端过滤）。 */
    public CursorPage<ErrandOrder> listMine(ActiveTenant actor, ListErrands query) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(query, "query");
        return orders.findPageByParty(query.role(), actor.tenantId(), actor.actorId(), query.cursor(),
                query.limit(), query.state());
    }


    /** 骑手接单广场（{@code GET /errand/orders/open}）：本校 {@code PAID 且无骑手} 的订单池。 */
    public CursorPage<ErrandOrder> openPool(ActiveTenant actor, String cursor, int limit) {
        Objects.requireNonNull(actor, "actor");
        if (!owner.isAcceptEnabled()) return emptyPage();
        if (owner.campusZones != null
                && !owner.campusZones.schoolPolicy(actor.tenantId()).acceptEnabled()) return emptyPage();
        return orders.findOpenPool(actor.tenantId(), cursor, ListErrands.pageSize(limit));
    }

    /**
     * 任务关键词搜索（{@code GET /errand/orders/search}）：本校"可接单 + 进行中"任务池按
     * 取货点/物品描述模糊匹配。keyword 归一化（trim；空白后不进谓词，退化为同池全量翻页）；
     * 长度闸门在交付层（契约 minLength=1/maxLength=64）。
     */
    public CursorPage<ErrandOrder> searchVisibleTasks(ActiveTenant actor, String keyword, String cursor,
                                                       int limit) {
        Objects.requireNonNull(actor, "actor");
        String normalized = keyword == null ? null : keyword.trim();
        boolean includeAwaitingAcceptance = owner.isAcceptEnabled()
                && (owner.campusZones == null
                || owner.campusZones.schoolPolicy(actor.tenantId()).acceptEnabled());
        return orders.findVisibleTasks(actor.tenantId(), normalized, cursor, ListErrands.pageSize(limit),
                includeAwaitingAcceptance);
    }

    private static CursorPage<ErrandOrder> emptyPage() {
        return new CursorPage<>(List.of(), null, false);
    }
}
