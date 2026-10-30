package com.feige.v2.infrastructure.realtime;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.port.RealtimeDeliveryPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 聊天扇出的<b>订阅侧</b>（IM 打磨 2026-10-24 R-1）：每个副本订阅
 * {@link RedisChatFanoutPublisher#CHANNEL}，把落在本副本连接表的收件人经<b>本地半区</b>
 * （{@link InMemoryRealtimeDelivery}，不经发布器——订阅侧绝不二次广播）推下去。
 *
 * <p>收件人不在本副本 → 本地半区 OFFLINE_QUEUED：静默忽略是正确语义（其它副本会处理，
 * 或收件人离线由补发兜底）。本地写成功后补齐投递事实（{@code delivered_at}）：跨副本
 * 投递的发送方一侧拿到的是 ROUTED_REMOTE（不落投递事实），真源必须在连接所在副本落库。
 *
 * <p>失败语义：报文解析失败按坏报文丢弃并记 ERROR——pub/sub 无重投，重试没有意义，
 * 消息事实在库保证数据不丢。负载形状必须与发布侧 {@code toJson} 逐字段对齐，两侧由
 * 往返用例钉住。
 */
public final class RedisChatFanoutSubscriber implements MessageListener {

    private static final Logger log = LoggerFactory.getLogger(RedisChatFanoutSubscriber.class);
    private static final JsonMapper MAPPER = new JsonMapper();

    private final InMemoryRealtimeDelivery local;
    private final java.util.function.Consumer<RealtimeDeliveryPort.Receipt> deliveredListener;
    private com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();

    public RedisChatFanoutSubscriber(InMemoryRealtimeDelivery local,
                                     java.util.function.Consumer<RealtimeDeliveryPort.Receipt> deliveredListener) {
        this.local = Objects.requireNonNull(local, "local");
        this.deliveredListener = deliveredListener;
    }

    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            forward(MAPPER.readTree(new String(message.getBody(), StandardCharsets.UTF_8)));
        } catch (RuntimeException malformed) {
            log.error("聊天扇出报文处理失败（本副本丢弃；消息事实在库，不丢数据）", malformed);
        }
    }

    /** 解析 + 本地投递：包级私有供往返契约测试直呼。 */
    void forward(JsonNode payload) {
        RealtimeDeliveryPort.Receipt receipt = new RealtimeDeliveryPort.Receipt(
                PublicId.parse(requireText(payload, "recipientId")),
                PublicId.parse(requireText(payload, "conversationId")),
                PublicId.parse(requireText(payload, "messageId")),
                requireText(payload, "payloadText"),
                requireText(payload, "eventId"));
        if (payload.path("replacement").asBoolean(false)) {
            // 撤回占位替换：撤回事实已在库（recalled_at），推送只是体验面，无需补投递事实
            local.replaceDelivered(receipt);
            return;
        }
        RealtimeDeliveryPort.Result result = local.deliver(receipt);
        if (result.outcome() == RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL) {
            metrics.wsRelayCrossInstance("delivered");
        }
        if (result.outcome() == RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL && deliveredListener != null) {
            try {
                deliveredListener.accept(receipt);
            } catch (RuntimeException listenerFailed) {
                // 补投递事实失败不反噬订阅线程：消息仍会被重连补发路径再置一次（幂等 UPDATE）
                log.warn("聊天扇出投递事实补记失败 recipient={} code={}", receipt.recipientId(),
                        listenerFailed.getClass().getSimpleName());
            }
        }
    }

    private static String requireText(JsonNode payload, String field) {
        String value = payload.path(field).asText(null);
        if (value == null || value.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("聊天扇出报文缺少 " + field);
        }
        return value;
    }
}
