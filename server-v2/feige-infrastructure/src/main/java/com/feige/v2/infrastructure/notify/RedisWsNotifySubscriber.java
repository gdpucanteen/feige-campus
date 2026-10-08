package com.feige.v2.infrastructure.notify;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.RealtimeDeliveryPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * WS 通知扇出的<b>订阅侧</b>（fullaudit-20261006 D-FA-002）：每个副本经
 * {@code RedisMessageListenerContainer} 订阅 {@code feige.v2.ws.notify.*}（发布侧
 * {@link RedisWsNotificationChannelAdapter} 同款频道前缀），把落在本副本连接表的
 * 收件人经本地 {@link RealtimeDeliveryPort} 推下去。
 *
 * <p>收件人不在本副本 → {@code OFFLINE_QUEUED}：站内信事实已在库，上线补发由
 * notification 的离线路径承担——静默不投是<b>正确语义</b>，与本适配器头注的约定对称。
 *
 * <p>失败语义：报文解析失败按坏报文丢弃并记 ERROR——pub/sub 无重投，重试没有意义；
 * 站内信事实在库保证数据不丢。负载解析形状必须与发布侧 {@code toJson} 逐字段对齐，
 * 两侧由 {@code RedisWsNotifySubscriberTest} 的往返用例钉住。
 */
public final class RedisWsNotifySubscriber implements MessageListener {

    private static final Logger log = LoggerFactory.getLogger(RedisWsNotifySubscriber.class);
    private static final JsonMapper MAPPER = new JsonMapper();

    private final RealtimeDeliveryPort realtime;

    public RedisWsNotifySubscriber(RealtimeDeliveryPort realtime) {
        this.realtime = Objects.requireNonNull(realtime, "realtime");
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            forward(MAPPER.readTree(new String(message.getBody(), StandardCharsets.UTF_8)));
        } catch (RuntimeException malformed) {
            log.error("WS 通知扇出报文处理失败（本副本丢弃；站内信事实在库，不丢数据）", malformed);
        }
    }

    /** 解析 + 本地投递：包级私有供往返契约测试直呼。 */
    void forward(JsonNode payload) {
        PublicId recipientId = PublicId.parse(requireText(payload, "recipientId"));
        PublicId notificationId = PublicId.parse(requireText(payload, "notificationId"));
        RealtimeDeliveryPort.Result result = realtime.deliver(new RealtimeDeliveryPort.Receipt(
                recipientId, null, notificationId, payload.toString(), notificationId.value()));
        if (result.outcome() != RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL) {
            // 收件人连在别的副本（理论上 pattern 订阅下也会收到同一条广播）或离线：
            // 本副本无事可做，不打日志刷屏。
            log.debug("WS 通知未落在本副本 outcome={} notificationId={} recipient={}",
                    result.outcome(), notificationId, recipientId);
        }
    }

    private static String requireText(JsonNode payload, String field) {
        String value = payload.path(field).asText(null);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("WS 通知扇出报文缺少 " + field);
        }
        return value;
    }
}
