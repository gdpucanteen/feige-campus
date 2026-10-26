package com.feige.v2.infrastructure.notify;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import tools.jackson.databind.json.JsonMapper;
import com.feige.v2.platform.notification.NotificationDelivery;
import com.feige.v2.platform.port.NotificationChannelGateway;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * WebSocket 通知渠道的<b>跨副本扇出</b>实现：通知负载发布到 Redis pub/sub 频道
 * （{@code feige.v2.ws.notify.<tenantId>}），每个应用副本的 WS 网关订阅同一频道，
 * 把落在自己连接表里的收件人推下去。
 *
 * <p>为什么经 Redis 而不是直接找本地连接表：通知事实在 platform，而 WS 连接表在 web 层
 * ——两个上下文不互相 import；且多副本下"收件人连在哪个副本"只有频道广播后才知道。
 * 副本收不到任何匹配连接时静默丢弃是<b>正确语义</b>（收件人离线，站内信事实已在库，
 * 上线补发由 direct_message/notification 的离线路径承担）。
 *
 * <p>失败语义：Redis 不可达 → {@link ChannelException}(retryable=true)，进渠道重试任务；
 * 负载本身是纯内存 JSON 拼装，没有不可重试的失败面。投递出去即返回——订阅侧的
 * WS 会话写入是异步投影，失败由订阅侧日志与重连补偿，不回传本渠道。
 */
public final class RedisWsNotificationChannelAdapter implements NotificationChannelGateway {

    private static final JsonMapper MAPPER = new JsonMapper();
    public static final String CHANNEL_PREFIX = "feige.v2.ws.notify.";

    private final StringRedisTemplate redis;

    public RedisWsNotificationChannelAdapter(StringRedisTemplate redis) {
        this.redis = Objects.requireNonNull(redis, "redis");
    }

    @Override
    public NotificationDelivery.Channel channel() {
        return NotificationDelivery.Channel.WEBSOCKET;
    }

    @Override
    public void deliver(NotificationDelivery delivery) throws ChannelException {
        try {
            redis.convertAndSend(CHANNEL_PREFIX + delivery.tenantId(), toJson(delivery));
        } catch (RedisConnectionFailureException unavailable) {
            throw new ChannelException("WS 通知扇出失败（Redis 不可达）notificationId="
                    + delivery.notificationId(), unavailable, true);
        }
    }

    private static String toJson(NotificationDelivery delivery) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("notificationId", delivery.notificationId() == null ? null : delivery.notificationId().value());
        payload.put("tenantId", delivery.tenantId());
        payload.put("recipientId", delivery.recipientId() == null ? null : delivery.recipientId().value());
        payload.put("kind", delivery.kind());
        payload.put("title", delivery.title());
        payload.put("body", delivery.body());
        payload.put("route", delivery.route());
        payload.put("masked", delivery.masked());
        payload.put("traceId", delivery.traceId());
        try {
            return MAPPER.writeValueAsString(payload);
        } catch (Exception ex) {
            // 固定形状的 Map 不可能序列化失败；一旦失败说明形状被改，显式失败而不是静默丢通知
            throw new IllegalStateException("WS 通知负载序列化失败", ex);
        }
    }
}
