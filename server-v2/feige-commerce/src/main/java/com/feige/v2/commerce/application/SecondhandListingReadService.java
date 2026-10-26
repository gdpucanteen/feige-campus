package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import com.feige.v2.commerce.config.CommercePolicy;
import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.support.OrderTimeoutPolicy;
import com.feige.v2.commerce.domain.trade.SecondhandOrder;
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

    public SecondhandListingReadService(SecondhandOrderRepository orders, CommercePolicy policy,
                                        TimeProvider time) {
        this.orders = Objects.requireNonNull(orders, "orders");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.time = Objects.requireNonNull(time, "time");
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
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(orderId, "orderId");
        SecondhandOrder order = orders.findById(orderId)
                .filter(loaded -> loaded.tenantId() == actor.tenantId())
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
            case PAYMENT_TIMEOUT -> toTasks(orders.findAwaitingPaymentBefore(now.minus(timeouts.paymentWindow()),
                    query.cursor(), query.limit()), kind, order -> order.paymentDeadline(timeouts));
            case SHIPMENT_OVERDUE -> toTasks(orders.findPaidNotShippedBefore(now.minus(timeouts.shipmentWindow()),
                    query.cursor(), query.limit()), kind, order -> timeouts.shipmentDeadline(order.paidAt()));
            case AUTO_CONFIRM -> toTasks(orders.findShippedBefore(now.minus(timeouts.autoConfirmAfterShipment()),
                    query.cursor(), query.limit()), kind, order -> order.autoConfirmDeadline(timeouts));
            case REFUND_AUTO_APPROVAL -> toTasks(orders.findPendingRefundBefore(
                    now.minus(policy.settlementRetryDelay()), query.cursor(), query.limit()), kind,
                    order -> order.cancelledAt() == null ? null
                            : order.cancelledAt().plus(policy.settlementRetryDelay()));
            case SETTLEMENT_SUBMIT -> toTasks(orders.findAwaitingSettlementBefore(
                    now.minus(policy.settlementRetryDelay()), query.cursor(), query.limit()), kind,
                    order -> order.completedAt() == null ? null
                            : order.completedAt().plus(policy.settlementRetryDelay()));
            case AUTO_RELEASE -> toTasks(orders.findConfirmedAwaitingReleaseBefore(
                    now.minus(java.time.Duration.ofDays(7)), query.cursor(), query.limit()), kind,
                    order -> order.receivedAt() == null ? null
                            : order.receivedAt().plus(java.time.Duration.ofDays(7)));
        };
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
