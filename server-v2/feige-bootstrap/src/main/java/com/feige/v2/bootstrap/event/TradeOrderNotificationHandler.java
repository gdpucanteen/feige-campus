package com.feige.v2.bootstrap.event;

import java.util.Objects;
import java.util.Set;

import tools.jackson.databind.JsonNode;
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

    /** 通知类型（{@code notification.kind} 列）：二手订单状态统一归 TRADE_ORDER，跑腿接单归 ERRAND_ACCEPTED。 */
    public static final String KIND_TRADE_ORDER = "TRADE_ORDER";
    public static final String KIND_ERRAND_ACCEPTED = "ERRAND_ACCEPTED";
    public static final String KIND_RIDER_CERT = "RIDER_CERT";
    /** 定向邀约（V175）：被邀骑手收到"有人点名请你接单"，与接单成功（ERRAND_ACCEPTED）分开两个 kind。 */
    public static final String KIND_ERRAND_RIDER_INVITE = "ERRAND_RIDER_INVITE";

    private static final String SECONDHAND_ORDER = "secondhand_order";
    private static final String ERRAND_ORDER = "errand_order";
    /**
     * V2 真实落地页（NT-06）：route 是微信订阅消息/服务号的 page 参数，必须指向小程序
     * {@code app.config.ts} 实际注册的页面。二手订单在 V2 没有 order-detail 页——
     * {@code v2/pages-trade/secondhand-order} 按商品（listingId）加载，订单号直开会落空，
     * 与站内面板的兜底口径一致按角色落买家/卖家订单列表 tab（页内 {@code ?tab=} 直达）。
     */
    private static final String ROUTE_SECONDHAND_BUYER = "/v2/pages-trade/secondhand-order/index?tab=BUYER";
    private static final String ROUTE_SECONDHAND_SELLER = "/v2/pages-trade/secondhand-order/index?tab=SELLER";
    private static final String ROUTE_ERRAND_ORDER = "/v2/pages-trade/errand-order/index?id=";
    private static final String ROUTE_RIDER_CERT = "/v2/pages-trade/rider-onboarding/index";
    /** 骑手待办页（V175 注册页）：邀约通知点进去直达"待我回应"，而不是先落到订单详情再自己找。 */
    private static final String ROUTE_RIDER_INVITES = "/v2/pages-trade/rider-invites/index";

    private final NotificationApplicationService notifications;
    /** 后台模板覆盖（阶段 5.10）；null = 未装配，全部走内置文案。 */
    private final com.feige.v2.commerce.port.SecondhandNotificationTemplatePort templateOverrides;

    public TradeOrderNotificationHandler(NotificationApplicationService notifications) {
        this(notifications, null);
    }

    public TradeOrderNotificationHandler(NotificationApplicationService notifications,
                                         com.feige.v2.commerce.port.SecondhandNotificationTemplatePort templateOverrides) {
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.templateOverrides = templateOverrides;
    }

    /** secondhand.shipped：卖家已发货 → 通知买家（含快递单号，负载里有什么带什么）。 */
    public String onSecondhandShipped(DomainEventEnvelope<?> envelope) {
        JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId orderId = EventPayloads.requirePublicId(payload, "orderId");
        PublicId buyerId = EventPayloads.requirePublicId(payload, "buyerId");
        PublicId sellerId = EventPayloads.requirePublicId(payload, "sellerId");
        String trackingNo = EventPayloads.optionalText(payload, "trackingNo");
        var override = overrideOf(EventPayloads.requireTenant(envelope), buyerId, "secondhand.order.shipped");
        java.util.Map<String, String> params = java.util.Map.of(
                "orderId", orderId.value(),
                "trackingNo", trackingNo == null ? "" : trackingNo);
        String title = override == null ? "您的二手订单已发货" : render(override.title(), params);
        String body = override == null
                ? (trackingNo == null ? null : "快递单号：" + trackingNo)
                : (override.body() == null ? null : render(override.body(), params));
        return notify(envelope, buyerId, sellerId, KIND_TRADE_ORDER, "SECONDHAND_SHIPPED", SECONDHAND_ORDER,
                orderId, ROUTE_SECONDHAND_BUYER, title, body);
    }

    /** secondhand.completed：买家确认收货 → 通知卖家（货款从冻结进入待结算）。 */
    public String onSecondhandCompleted(DomainEventEnvelope<?> envelope) {
        JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId orderId = EventPayloads.requirePublicId(payload, "orderId");
        PublicId buyerId = EventPayloads.requirePublicId(payload, "buyerId");
        PublicId sellerId = EventPayloads.requirePublicId(payload, "sellerId");
        long heldMinor = EventPayloads.requireLong(payload, "heldMinor");
        var override = overrideOf(EventPayloads.requireTenant(envelope), sellerId, "secondhand.order.completed");
        java.util.Map<String, String> params = java.util.Map.of(
                "orderId", orderId.value(), "amount", String.valueOf(heldMinor));
        String title = override == null ? "订单已完成，货款待结算" : render(override.title(), params);
        String body = override == null ? "解冻货款 " + heldMinor + " 分" : render(override.body(), params);
        return notify(envelope, sellerId, buyerId, KIND_TRADE_ORDER, "SECONDHAND_COMPLETED", SECONDHAND_ORDER,
                orderId, ROUTE_SECONDHAND_SELLER, title, body);
    }

    /** secondhand.refundFinal：退款终态 → 通知买家（系统终态，无操作者）。 */
    public String onSecondhandRefundFinal(DomainEventEnvelope<?> envelope) {
        JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId orderId = EventPayloads.requirePublicId(payload, "orderId");
        PublicId buyerId = EventPayloads.requirePublicId(payload, "buyerId");
        String paymentState = EventPayloads.requireText(payload, "paymentState");
        long refundedMinor = EventPayloads.requireLong(payload, "refundedMinor");
        var override = overrideOf(EventPayloads.requireTenant(envelope), buyerId,
                com.feige.v2.commerce.domain.policy.SecondhandNotificationKeys.REFUND_FINAL);
        java.util.Map<String, String> params = java.util.Map.of(
                "orderId", orderId.value(), "amount", String.valueOf(refundedMinor), "state", paymentState);
        String title = override == null ? "您的退款已处理完成" : render(override.title(), params);
        String body = override == null ? "退款金额 " + refundedMinor + " 分，状态：" + paymentState
                : render(override.body(), params);
        return notify(envelope, buyerId, null, KIND_TRADE_ORDER, "SECONDHAND_REFUND_FINAL", SECONDHAND_ORDER,
                orderId, ROUTE_SECONDHAND_BUYER, title, body);
    }

    // ------------------------------------------------------------------ 模板覆盖（阶段 5.10）

    /** 覆盖查找：端口未装配/租户未配置/键不匹配一律 null（内置文案兜底），查询异常视为未配置。 */
    private com.feige.v2.commerce.port.SecondhandNotificationTemplatePort.Override overrideOf(
            long tenantId, PublicId recipientId, String templateKey) {
        if (templateOverrides == null) {
            return null;
        }
        try {
            return templateOverrides.find(tenantId, recipientId, templateKey).orElse(null);
        } catch (RuntimeException failure) {
            return null;
        }
    }

    /** 占位符替换：{key} 形式，未知占位原样保留（不吞文本）。 */
    static String render(String template, java.util.Map<String, String> params) {
        String rendered = template;
        for (java.util.Map.Entry<String, String> entry : params.entrySet()) {
            rendered = rendered.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return rendered;
    }

    /** errand.accepted：骑手接单 → 通知发布人。 */
    public String onErrandAccepted(DomainEventEnvelope<?> envelope) {
        JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId orderId = EventPayloads.requirePublicId(payload, "orderId");
        PublicId riderId = EventPayloads.requirePublicId(payload, "riderId");
        PublicId publisherId = EventPayloads.requirePublicId(payload, "publisherId");
        return notify(envelope, publisherId, riderId, KIND_ERRAND_ACCEPTED, "ERRAND_ACCEPTED", ERRAND_ORDER,
                orderId, ROUTE_ERRAND_ORDER + orderId.value(), "你的跑腿订单已被接单", null);
    }

    /** errand.riderApproved：管理端审批通过 → 通知骑手本人可开始接单（S3）。 */
    public String onRiderApproved(DomainEventEnvelope<?> envelope) {
        PublicId riderId = PublicId.parse(envelope.aggregateId());
        return notify(envelope, riderId, null, KIND_RIDER_CERT, "ERRAND_RIDER_APPROVED", "rider_profile",
                riderId, ROUTE_RIDER_CERT, "骑手认证已通过", "骑手认证已通过，可开始接单");
    }

    /** errand.riderDenied：管理端驳回 → 通知骑手本人（含驳回原因，S3）。 */
    public String onRiderDenied(DomainEventEnvelope<?> envelope) {
        JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId riderId = PublicId.parse(envelope.aggregateId());
        String reason = EventPayloads.optionalText(payload, "reason");
        String body = reason == null || reason.isBlank()
                ? "骑手认证未通过，请重新提交材料"
                : "骑手认证未通过：" + reason;
        return notify(envelope, riderId, null, KIND_RIDER_CERT, "ERRAND_RIDER_DENIED", "rider_profile",
                riderId, ROUTE_RIDER_CERT, "骑手认证未通过", body);
    }

    /** errand.riderInvited：后台指名请某位骑手接单 → 通知骑手本人（点进去落"定向邀约"待办）。 */
    public String onErrandRiderInvited(DomainEventEnvelope<?> envelope) {
        JsonNode payload = EventPayloads.payloadOf(envelope);
        PublicId orderId = EventPayloads.requirePublicId(payload, "orderId");
        PublicId riderId = EventPayloads.requirePublicId(payload, "riderId");
        String orderNo = EventPayloads.optionalText(payload, "orderNo");
        String ttlMinutes = EventPayloads.optionalText(payload, "ttlMinutes");
        String body = orderNo == null
                ? "后台点名请你接单，打开「定向邀约」看看"
                : "订单 " + orderNo + " 邀你接单，请在 " + (ttlMinutes == null ? "有效期内" : ttlMinutes + " 分钟内")
                        + "回应";
        // actor 传 null（系统动作），并把事件 ID 作为去重令牌：同一轮事件重放仍只提醒一次，
        // 同一管理员重邀或换管理员重邀则因新事件 ID 产生新提醒，不会被上一轮通知吞掉。
        return notify(envelope, riderId, null, KIND_ERRAND_RIDER_INVITE, "ERRAND_RIDER_INVITED", ERRAND_ORDER,
                orderId, ROUTE_RIDER_INVITES, "有人点名请你接单", body, envelope.eventId());
    }

    private String notify(DomainEventEnvelope<?> envelope, PublicId recipientId, PublicId actorId,
                          String kind, String action, String targetType, PublicId targetId,
                          String route, String title, String body) {
        return notify(envelope, recipientId, actorId, kind, action, targetType, targetId, route, title, body, null);
    }

    private String notify(DomainEventEnvelope<?> envelope, PublicId recipientId, PublicId actorId,
                          String kind, String action, String targetType, PublicId targetId,
                          String route, String title, String body, String dedupeToken) {
        NotificationApplicationService.NotificationOutcome outcome = notifications.notifyRecipient(
                new NotificationApplicationService.NotificationCommand(
                        EventPayloads.requireTenant(envelope), recipientId, actorId, action, kind,
                        targetType, targetId, null, envelope.eventId(), title, body, route,
                        null, null,
                        // 站内 WS + 微信订阅消息 + 服务号模板消息三路：渠道开关/模板 ID 由
                        // notification_channel_config 按 kind 决定；未配置/未绑 openid 时由渠道
                        // fail-closed 降级为仅站内信。
                        Set.of(NotificationDelivery.Channel.WEBSOCKET,
                                NotificationDelivery.Channel.WECHAT_SUBSCRIBE,
                                NotificationDelivery.Channel.WECHAT_OFFICIAL),
                        envelope.traceId(), dedupeToken));
        return action + ":" + outcome.status()
                + (outcome.notificationId() == null ? "" : ":" + outcome.notificationId().value());
    }
}
