package com.feige.v2.bootstrap.event;

import java.util.Objects;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.notification.NotificationApplicationService;
import com.feige.v2.platform.notification.NotificationDelivery;

/**
 * 交易状态事件（feige.v2.trade.queue）→ 订单相关方站内通知。
 *
 * <p>接的四个事件与收件人，全部取自负载里的<b>既有事实字段</b>（生产者：
 * commerce 上下文 {@code TradeApplicationService} / {@code ErrandApplicationService}）：
 * <table>
 *   <tr><th>事件</th><th>负载字段</th><th>收件人</th><th>操作者</th></tr>
 *   <tr><td>secondhand.shipped</td><td>orderId, buyerId, sellerId, trackingNo</td>
 *       <td>买家</td><td>卖家（发货人）</td></tr>
 *   <tr><td>secondhand.completed</td><td>orderId, buyerId, sellerId, heldMinor</td>
 *       <td>卖家</td><td>买家（确认收货人）</td></tr>
 *   <tr><td>secondhand.refundFinal</td><td>orderId, buyerId, paymentState, refundedMinor</td>
 *       <td>买家</td><td>system（系统终态）</td></tr>
 *   <tr><td>errand.accepted</td><td>orderId, riderId, publisherId</td>
 *       <td>发布人</td><td>骑手（接单人）</td></tr>
 * </table>
 *
 * <p><b>errand.delivered 与 errand.settlementDue 不接</b>：前者负载只有
 * {@code (orderId, riderId, evidenceReference)}，收件人（发布人）不在负载里，解析它要回查
 * 订单库——本处理器不猜；后者是结算触发事实，归资金侧 worker 领取，通知不是它的第一消费者
 * （登记表一个 (queue, eventType) 只允许一个处理器，不能抢占）。它们留在
 * {@code V2EventConsumerConfiguration} 的 WARN 点名清单里。
 *
 * <p>金额直接以"分"呈现（事件负载的口径），本类不做任何汇率/格式换算。
 * 幂等：Inbox（eventId）+ 通知事实唯一键（recipient + actor:action:targetType:targetId），
 * 同一订单状态只通知一次，重放安全。
 */
public final class TradeOrderNotificationHandler {

    /** 通知类型（{@code notification.kind} 列）：交易状态类统一归 TRADE。 */
    public static final String KIND = "TRADE";

    private static final String SECONDHAND_ORDER = "secondhand_order";
    private static final String ERRAND_ORDER = "errand_order";

    private final NotificationApplicationService notifications;

    public TradeOrderNotificationHandler(NotificationApplicationService notifications) {
        this.notifications = Objects.requireNonNull(notifications, "notifications");
    }

    /** secondhand.shipped：卖家已发货 → 通知买家（含快递单号，负载里有什么带什么）。 */
    public String onSecondhandShipped(DomainEventEnvelope<?> envelope) {
        JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId orderId = EventPayloads.requirePublicId(payload, "orderId");
        PublicId buyerId = EventPayloads.requirePublicId(payload, "buyerId");
        PublicId sellerId = EventPayloads.requirePublicId(payload, "sellerId");
        String trackingNo = EventPayloads.optionalText(payload, "trackingNo");
        return notify(envelope, buyerId, sellerId, "SECONDHAND_SHIPPED", SECONDHAND_ORDER, orderId,
                "您的二手订单已发货",
                trackingNo == null ? null : "快递单号：" + trackingNo);
    }

    /** secondhand.completed：买家确认收货 → 通知卖家（货款从冻结进入待结算）。 */
    public String onSecondhandCompleted(DomainEventEnvelope<?> envelope) {
        JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId orderId = EventPayloads.requirePublicId(payload, "orderId");
        PublicId buyerId = EventPayloads.requirePublicId(payload, "buyerId");
        PublicId sellerId = EventPayloads.requirePublicId(payload, "sellerId");
        long heldMinor = EventPayloads.requireLong(payload, "heldMinor");
        return notify(envelope, sellerId, buyerId, "SECONDHAND_COMPLETED", SECONDHAND_ORDER, orderId,
                "订单已完成，货款待结算",
                "解冻货款 " + heldMinor + " 分");
    }

    /** secondhand.refundFinal：退款终态 → 通知买家（系统终态，无操作者）。 */
    public String onSecondhandRefundFinal(DomainEventEnvelope<?> envelope) {
        JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId orderId = EventPayloads.requirePublicId(payload, "orderId");
        PublicId buyerId = EventPayloads.requirePublicId(payload, "buyerId");
        String paymentState = EventPayloads.requireText(payload, "paymentState");
        long refundedMinor = EventPayloads.requireLong(payload, "refundedMinor");
        return notify(envelope, buyerId, null, "SECONDHAND_REFUND_FINAL", SECONDHAND_ORDER, orderId,
                "您的退款已处理完成",
                "退款金额 " + refundedMinor + " 分，状态：" + paymentState);
    }

    /** errand.accepted：骑手接单 → 通知发布人。 */
    public String onErrandAccepted(DomainEventEnvelope<?> envelope) {
        JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId orderId = EventPayloads.requirePublicId(payload, "orderId");
        PublicId riderId = EventPayloads.requirePublicId(payload, "riderId");
        PublicId publisherId = EventPayloads.requirePublicId(payload, "publisherId");
        return notify(envelope, publisherId, riderId, "ERRAND_ACCEPTED", ERRAND_ORDER, orderId,
                "你的跑腿订单已被接单", null);
    }

    private String notify(DomainEventEnvelope<?> envelope, PublicId recipientId, PublicId actorId,
                          String action, String targetType, PublicId targetId, String title, String body) {
        NotificationApplicationService.NotificationOutcome outcome = notifications.notifyRecipient(
                new NotificationApplicationService.NotificationCommand(
                        EventPayloads.requireTenant(envelope), recipientId, actorId, action, KIND,
                        targetType, targetId, null, envelope.eventId(), title, body,
                        null, null, Set.of(NotificationDelivery.Channel.WEBSOCKET), envelope.traceId()));
        return action + ":" + outcome.status()
                + (outcome.notificationId() == null ? "" : ":" + outcome.notificationId().value());
    }
}
