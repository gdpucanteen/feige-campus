package com.feige.v2.commerce.application;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.OrderTimeoutPolicy;
import com.feige.v2.commerce.domain.support.PaymentState;
import com.feige.v2.commerce.domain.support.SettlementState;
import com.feige.v2.commerce.domain.support.TradeDeadlineSource;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
import com.feige.v2.commerce.domain.trade.TradeEscrowState;
import com.feige.v2.commerce.domain.trade.TradeOrderState;
import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * 二手交易只读模型 / 查询服务（R-14 上帝类拆分第一刀）。
 *
 * <p>承接原 {@link TradeApplicationService} 里的三个纯读方法：
 * <ul>
 *   <li>{@link #listMine}：{@code GET /secondhand/orders} 的卖家/买家视角列表；</li>
 *   <li>{@link #findForActor}：{@code GET /secondhand/orders/{id}} 的单单读取与访问判定；</li>
 *   <li>{@link #dueTimeouts}：超时扫描的只读游标（不写、不投递、不起线程）。</li>
 * </ul>
 *
 * <p><b>本轮边界（行为不变）</b>：三个方法的方法体与原实现逐行等价，只迁移位置；写路径、状态机、
 * 事务边界、资金/仲裁逻辑、公开 API 签名与模型均未改动。{@code TradeApplicationService} 保留同名
 * 公开方法作为门面委托，Controller / worker / IT 调用点零改动。
 *
 * <p><b>临时耦合说明</b>：入参/出参仍复用 {@code TradeApplicationService} 的嵌套 record
 * （{@code ListOrders}/{@code ScanQuery}/{@code TimeoutTask}/{@code TimeoutKind}）——移动 record 会改变
 * 公开类型全限定名、破坏 API 与调用点，属于下一刀（"API 迁移窗口"）的范围，本轮刻意不做。
 * 类为包内唯一只读协作者，装配在 {@link TradeApplicationService} 构造器内完成（构造器签名不变），
 * 因此既有的 17 个构造器调用点（bootstrap IT / commerce 单测）无需改动。
 */
public final class SecondhandListingReadService {

    private final SecondhandOrderRepository orders;
    private final CommercePolicy policy;
    private final TimeProvider time;
    /** 热供值：交付层接线后每次扫描读当前设置；未接线（null）时保持既有静态窗口行为。 */
    private volatile TradeDeadlineSource deadlines;

    /** 节点时限（V183）：兜底放款等待按租户读；未接线时沿用原固定 7 天，旧装配行为不变。 */
    private volatile SecondhandTradeNodeSettingsService nodeSettings;

    public SecondhandListingReadService(SecondhandOrderRepository orders, CommercePolicy policy,
                                        TimeProvider time) {
        this.orders = Objects.requireNonNull(orders, "orders");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 装配层后置接线：传 {@code null} 等于回到静态窗口，不允许静默改成“永不超时”。 */
    public void setTradeDeadlines(TradeDeadlineSource source) {
        this.deadlines = source;
    }

    /** 装配层后置接线（V183）：兜底放款等待按租户读；{@code null} = 沿用原固定 7 天。 */
    public void setTradeNodeSettings(SecondhandTradeNodeSettingsService service) {
        this.nodeSettings = service;
    }

    /**
     * 买家自动确认截止时刻：与 {@code dueTimeouts(AUTO_CONFIRM)} 同一口径。
     * 未接线（{@code deadlines == null}）走静态 {@link CommercePolicy}；设置 0 返回 empty，客户端据此不显示倒计时。
     */
    public Optional<Instant> autoConfirmDeadline(SecondhandOrder order) {
        Objects.requireNonNull(order, "order");
        if (order.shippedAt() == null) {
            return Optional.empty();
        }
        Optional<Duration> window = deadlines == null
                ? Optional.of(policy.timeouts().autoConfirmAfterShipment())
                : deadlines.buyerAutoConfirmWindow();
        return window.map(value -> order.shippedAt().plus(value));
    }

    /**
     * 买家付款截止时刻（V184）：与 {@code dueTimeouts(PAYMENT_TIMEOUT)} 同一口径。
     *
     * <p>只在 {@code AWAITING_PAYMENT} 且已接线时给值；设置 0（不自动关单）返回 empty，客户端据此不显示倒计时——
     * 不能让买家看到一个"到点也不会发生任何事"的截止。
     */
    public Optional<Instant> paymentDeadline(SecondhandOrder order) {
        Objects.requireNonNull(order, "order");
        if (!order.paymentRequired() || order.createdAt() == null
                || order.orderState() != TradeOrderState.RESERVED) {
            return Optional.empty();
        }
        Optional<Duration> window = deadlines == null
                ? Optional.of(policy.timeouts().paymentWindow())
                : deadlines.paymentWindow();
        return window.map(value -> order.createdAt().plus(value));
    }

    /**
     * 卖家发货截止时刻：与 {@code dueTimeouts(SHIPMENT_OVERDUE)} 同一口径。
     *
     * <p>只在"已付款未发货"给值；设置 0（不自动关单）返回 empty。
     */
    public Optional<Instant> shipmentDeadline(SecondhandOrder order) {
        Objects.requireNonNull(order, "order");
        if (order.paidAt() == null || order.shippedAt() != null) {
            return Optional.empty();
        }
        Optional<Duration> window = deadlines == null
                ? Optional.of(policy.timeouts().shipmentWindow())
                : deadlines.shipmentWindow();
        return window.map(value -> order.paidAt().plus(value));
    }

    /**
     * 评价截止时刻（2026-11-14）：订单完结后，当前配置的窗口走完就不可再评。
     *
     * <p>与评价端点 {@code SecondhandTransactionRatingApplicationService#rate} 同一口径（同读
     * {@link TradeDeadlineSource#ratingWindow()}）；<b>空值两种含义</b>：未完结点，或运营把窗口设成 0
     * （= 不设限）。客户端只在有值时显示"评价将于何时截止"，不拿它当赖以隐藏入口的依据。
     */
    public Optional<Instant> ratingDeadline(SecondhandOrder order) {
        Objects.requireNonNull(order, "order");
        if (order.completedAt() == null) {
            return Optional.empty();
        }
        Optional<Duration> window = deadlines == null
                ? Optional.of(TradeDeadlineSource.DEFAULT_RATING_WINDOW)
                : deadlines.ratingWindow();
        return window.map(value -> order.completedAt().plus(value));
    }

    /**
     * 退款协商截止时刻（V187）：与 {@code dueTimeouts(REFUND_AUTO_APPROVAL)} 同一口径——
     * 客户看到的"卖家须在何时前处理"必须就是调度器据以自动通过的那一刻。
     *
     * <p>只在退款在途且有申请时刻时给值；设置 0（不自动通过）返回 empty，客户端据此不显示倒计时，
     * 免得买家看到一个"到点也不会发生任何事"的截止。
     */
    public Optional<Instant> refundDecisionDeadline(SecondhandOrder order) {
        Objects.requireNonNull(order, "order");
        if (order.paymentState() != PaymentState.REFUND_REQUESTED || order.cancelledAt() == null) {
            return Optional.empty();
        }
        Optional<Duration> window = deadlines == null
                ? Optional.of(policy.settlementRetryDelay())
                : deadlines.refundApproveWindow();
        return window.map(value -> order.cancelledAt().plus(value));
    }

    /**
     * 兜底放款截止时刻（V183 的 "兜底放款等待" 对外可读版）：确认收货后钱还压在担保里时，
     * 卖家最迟何时会被系统自动放款 = {@code receivedAt + 租户配置的天数}。
     *
     * <p>条件与 {@code applyTimeout(AUTO_RELEASE)} 完全同一条：{@code COMPLETED && escrow=RELEASE_READY
     * && settlement=NOT_SETTLED && receivedAt!=null && 无退款在途}。少判一条就会给卖家一个"到点也不会放款"的时刻。
     * 未接线节点配置时回落默认 7 天，与旧行为一致。
     */
    public Optional<Instant> autoReleaseDeadline(SecondhandOrder order) {
        Objects.requireNonNull(order, "order");
        if (order.orderState() != TradeOrderState.COMPLETED
                || order.escrowState() != TradeEscrowState.RELEASE_READY
                || order.settlementState() != SettlementState.NOT_SETTLED
                || order.receivedAt() == null
                || order.refundInFlight()) {
            return Optional.empty();
        }
        Duration grace;
        try {
            grace = nodeSettings == null
                    ? SecondhandTradeNodeSettings.DEFAULTS.autoReleaseGrace()
                    : nodeSettings.settings(order.tenantId()).autoReleaseGrace();
        } catch (RuntimeException readFailure) {
            // 展示口径可降级：配置表读不到时宁可不显示这个预计时刻，也不能让整个订单列表/详情 500。
            // 扫描判定走的是另一条路（{@code SecondhandOrderService#applyTimeout}），那里读失败保持 fail-closed、跳过本单。
            return Optional.empty();
        }
        return Optional.of(order.receivedAt().plus(grace));
    }

    /**
     * {@code GET /secondhand/orders}：我买到的 / 我卖出的。
     *
     * <p>租户取自服务端签发的 {@link ActiveTenant}，当事人取自 {@link ActiveTenant#actorId()}——
     * 两个条件都不可由请求体覆盖；请求体式的 {@code sellerId} 一律不参与判定。
     */
    public CursorPage<SecondhandOrder> listMine(ActiveTenant actor, TradeApplicationService.ListOrders query) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(query, "query");
        return orders.findPageByParty(query.role(), actor.tenantId(), actor.actorId(), query.cursor(),
                query.limit(), query.state());
    }

    /**
     * {@code GET /secondhand/orders/{id}}：只读自己参与的订单。
     *
     * <p>三段语义各有其因：
     * <ul>
     *   <li>不存在、或属于别的学校 → {@code RESOURCE_NOT_FOUND}。跨校不能用 403，否则单号本身
     *       就成了"这单在另一所学校存在"的判据；</li>
     *   <li>同校但既非买家也非卖家 → {@code ACCESS_DENIED}（契约在这里给的是 403）；</li>
     *   <li>管理员可读，用于客诉与仲裁处置，读取本身不产生任何状态迁移。</li>
     * </ul>
     */
    public SecondhandOrder findForActor(ActiveTenant actor, PublicId orderId) {
        return findForActor(actor, orderId, false);
    }

    SecondhandOrder findForActorForUpdate(ActiveTenant actor, PublicId orderId) {
        return findForActor(actor, orderId, true);
    }

    private SecondhandOrder findForActor(ActiveTenant actor, PublicId orderId, boolean lock) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(orderId, "orderId");
        SecondhandOrder order = (lock ? orders.findByIdInTenantForUpdate(orderId, actor.tenantId())
                : orders.findByIdInTenant(orderId, actor.tenantId()))
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("二手订单不存在: " + orderId));
        Invariant.check(actor.role().administrative() || order.buyerId().equals(actor.actorId())
                || order.sellerId().equals(actor.actorId()), ErrorCode.ACCESS_DENIED, "只能读取自己参与的订单");
        return order;
    }

    /** 只返回待处理游标，不自己起线程；调度器逐条回调 {@code TradeApplicationService#applyTimeout}。 */
    public CursorPage<TradeApplicationService.TimeoutTask> dueTimeouts(TradeApplicationService.TimeoutKind kind,
                                                                      TradeApplicationService.ScanQuery query) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(query, "query");
        OrderTimeoutPolicy timeouts = policy.timeouts();
        Instant now = time.now();
        return switch (kind) {
            // 支付超时（V184）：小时数后台可配（commerce.trade.paymentWindowMinutes）。
            // 0 = 不自动关单：不扫、不判，也不把 Duration.ZERO 塞进 OrderTimeoutPolicy（构造器要求正值）。
            case PAYMENT_TIMEOUT -> {
                Optional<Duration> window = deadlines == null
                        ? Optional.of(timeouts.paymentWindow())
                        : deadlines.paymentWindow();
                if (window.isEmpty()) {
                    yield emptyPage(query);
                }
                OrderTimeoutPolicy effective = timeouts.withPaymentWindow(window.get());
                yield toTasks(orders.findAwaitingPaymentBefore(now.minus(window.get()),
                        query.cursor(), query.limit()), kind, order -> order.paymentDeadline(effective));
            }
            case FREE_GIFT_CLAIM_TIMEOUT -> {
                CursorPage<SecondhandOrderRepository.FreeGiftClaimCandidate> candidates =
                        orders.findDueFreeGiftClaims(now, query.cursor(), query.limit());
                List<TradeApplicationService.TimeoutTask> tasks = candidates.items().stream()
                        .map(candidate -> new TradeApplicationService.TimeoutTask(candidate.order().orderId(),
                                candidate.order().tenantId(), kind, candidate.deadline()))
                        .toList();
                yield new CursorPage<>(tasks, candidates.nextCursor(), candidates.hasMore());
            }
            case SHIPMENT_OVERDUE -> {
                Optional<Duration> window = deadlines == null
                        ? Optional.of(timeouts.shipmentWindow())
                        : deadlines.shipmentWindow();
                // 0 = 不自动关单：不扫、不判、不把 Duration.ZERO 塞进 OrderTimeoutPolicy（构造器要求正值）。
                if (window.isEmpty()) {
                    yield emptyPage(query);
                }
                OrderTimeoutPolicy effective = timeouts.withShipmentWindow(window.get());
                yield toTasks(orders.findPaidNotShippedBefore(now.minus(window.get()),
                        query.cursor(), query.limit()), kind, order -> effective.shipmentDeadline(order.paidAt()));
            }
            case AUTO_CONFIRM -> {
                Optional<Duration> window = deadlines == null
                        ? Optional.of(timeouts.autoConfirmAfterShipment())
                        : deadlines.buyerAutoConfirmWindow();
                if (window.isEmpty()) {
                    yield emptyPage(query);
                }
                OrderTimeoutPolicy effective = timeouts.withAutoConfirmAfterShipment(window.get());
                yield toTasks(orders.findShippedBefore(now.minus(window.get()),
                        query.cursor(), query.limit()), kind, order -> order.autoConfirmDeadline(effective));
            }
            // 退款自动通过与结算重投以前借同一枚常量（都是 10 分钟，改一个动两个）；V187 拆开：
            // 重投间隔仍是启动期常量（技术节拍），退款窗口归运营，0 = 不自动通过、返回空页。
            case REFUND_AUTO_APPROVAL -> {
                Optional<Duration> window = deadlines == null
                        ? Optional.of(policy.settlementRetryDelay())
                        : deadlines.refundApproveWindow();
                if (window.isEmpty()) {
                    yield emptyPage(query);
                }
                Duration approveWindow = window.get();
                yield toTasks(orders.findPendingRefundBefore(now.minus(approveWindow),
                        query.cursor(), query.limit()), kind,
                        order -> order.cancelledAt() == null ? null
                                : order.cancelledAt().plus(approveWindow));
            }
            case SETTLEMENT_SUBMIT -> toTasks(orders.findAwaitingSettlementBefore(
                    now.minus(policy.settlementRetryDelay()), query.cursor(), query.limit()), kind,
                    order -> order.completedAt() == null ? null
                            : order.completedAt().plus(policy.settlementRetryDelay()));
            // 兜底放款（V183）：等待天数按租户可配（1~30 天）。扫描是跨租户一条 SQL、拿不到租户配置，
            // 所以候选窗必须取<b>最小</b>等待（1 天）这个超集：所有"可能已经到期"的单都先进来；
            // 取最大等待（30 天）会把设了 1 天的那家压到第 30 天才放，等于配置形同虚设。
            // 进来之后按订单租户算 deadline（见 releaseGrace），再把"还没到点"的丢回候选池——
            // 不能让调度器每 30 秒把同一批未到期的单重复入队一次。
            case AUTO_RELEASE -> {
                Instant releaseCandidateLine = now.minus(java.time.Duration.ofDays(
                        com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings
                                .MIN_AUTO_RELEASE_GRACE_DAYS));
                CursorPage<TradeApplicationService.TimeoutTask> candidates = toTasks(
                        orders.findConfirmedAwaitingReleaseBefore(releaseCandidateLine, query.cursor(), query.limit()),
                        kind, order -> order.receivedAt() == null ? null
                                : order.receivedAt().plus(releaseGrace(order.tenantId())));
                yield new CursorPage<>(candidates.items().stream()
                        .filter(task -> task.deadline() != null && !now.isBefore(task.deadline()))
                        .toList(), candidates.nextCursor(), candidates.hasMore());
            }
        };
    }

    /** 兜底放款等待（V183）：按租户配置算到期时刻；未接线/未配置回落 7 天。 */
    private java.time.Duration releaseGrace(long tenantId) {
        SecondhandTradeNodeSettingsService service = this.nodeSettings;
        return service == null
                ? com.feige.v2.commerce.domain.policy.SecondhandTradeNodeSettings.DEFAULTS.autoReleaseGrace()
                : service.settings(tenantId).autoReleaseGrace();
    }

    /** 设置已关闭该类扫描：返回空页而不是退回静态窗口，否则“0=不自动”会变成一句假话。 */
    private static CursorPage<TradeApplicationService.TimeoutTask> emptyPage(
            TradeApplicationService.ScanQuery query) {
        return new CursorPage<>(List.of(), query.cursor(), false);
    }

    private CursorPage<TradeApplicationService.TimeoutTask> toTasks(CursorPage<SecondhandOrder> page,
                                                                    TradeApplicationService.TimeoutKind kind,
                                                                    Function<SecondhandOrder, Instant> deadline) {
        List<TradeApplicationService.TimeoutTask> tasks = page.items().stream()
                .map(order -> new TradeApplicationService.TimeoutTask(order.orderId(), order.tenantId(), kind,
                        deadline.apply(order)))
                .filter(task -> task.deadline() != null)
                .toList();
        return new CursorPage<>(tasks, page.nextCursor(), page.hasMore());
    }
}
