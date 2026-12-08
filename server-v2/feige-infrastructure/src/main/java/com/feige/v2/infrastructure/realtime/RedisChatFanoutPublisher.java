package com.feige.v2.infrastructure.realtime;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.realtime.InMemoryRealtimeDelivery.Payload;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.RealtimeRouteToken;
import com.feige.v2.social.port.RealtimeDeliveryPort;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 私信实时投递的<b>跨副本扇出</b>装饰器（IM 打磨 2026-10-24 R-1）：包住本副本的
 * {@link InMemoryRealtimeDelivery}（本地半区），本地未命中（收件人不连在本副本）时经
 * Redis pub/sub 广播（频道 {@link #CHANNEL}），每个副本的 {@link RedisChatFanoutSubscriber}
 * 订阅同一频道、收件人落在自己连接表才本地写——与通知渠道的
 * {@code RedisWsNotificationChannelAdapter}/{@code RedisWsNotifySubscriber} 同一范式。
 *
 * <p>为什么是"本地未命中即广播"而不是按路由定向转发：路由令牌登记在<b>各副本本地内存</b>
 * （路由表不跨副本共享），发送方无法知道收件人挂在哪台副本。广播无回执、无副作用——
 * 收件人不在的副本静默忽略；连接所在副本的订阅侧推下去并补记投递事实
 * （{@code delivered_at} 真源在连接所在副本）。收件人连在本副本 → 本地直投，不广播。
 *
 * <p>失败语义：Redis 不可达 → 回 {@code OFFLINE_QUEUED}（调用方按离线路径落
 * {@code delivered_at IS NULL}，重连补发兜底）——扇出是<b>优化</b>而不是正确性依赖，
 * 绝不让 Redis 故障阻塞发送链。
 */
public final class RedisChatFanoutPublisher implements RealtimeDeliveryPort {

    /** 聊天扇出频道（固定单频道：负载自带 recipientId，副本自筛）。 */
    public static final String CHANNEL = "feige.v2.ws.chat";

    private static final JsonMapper MAPPER = new JsonMapper();

    private final InMemoryRealtimeDelivery local;
    private final StringRedisTemplate redis;
    private com.feige.v2.kernel.observability.V2Metrics metrics =
            com.feige.v2.kernel.observability.V2Metrics.noop();

    public RedisChatFanoutPublisher(InMemoryRealtimeDelivery local, StringRedisTemplate redis) {
        this.local = Objects.requireNonNull(local, "local");
        this.redis = Objects.requireNonNull(redis, "redis");
    }

    public void setMetrics(com.feige.v2.kernel.observability.V2Metrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    @Override
    public Result deliver(Receipt receipt) {
        Result localResult = local.deliver(receipt);
        if (localResult.outcome() == RealtimeDeliveryPort.Outcome.DELIVERED_LOCAL
                || localResult.outcome() == RealtimeDeliveryPort.Outcome.BACKPRESSURE) {
            // 收件人连在本副本：本地直投，无需广播
            return localResult;
        }
        // 本副本未命中（无路由/路由属其它副本）→ 无条件广播：
        // 路由表是各副本本地内存，发送方无法知道收件人挂在哪台副本——广播无回执、
        // 无副作用（收件人不在的副本静默忽略），连接所在副本的订阅侧推下去并补记
        // delivered_at。本副本如实回 OFFLINE_QUEUED（本副本确实没投递）。
        // tryFanout 任何路径（含 Redis 不可达）都返回非空 Result：成功路由回 ROUTED_REMOTE，
        // 失败按 OFFLINE_QUEUED（与本地未命中语义一致），无需再判空。
        return tryFanout(receipt, false);
    }

    @Override
    public boolean replaceDelivered(Receipt receipt) {
        if (local.replaceDelivered(receipt)) {
            return true;
        }
        return tryFanout(receipt, true) != null;
    }

    @Override
    public Outcome planFor(PublicId recipientId) {
        // 计划判定只依赖路由事实（归属哪台副本/离线），与扇出与否无关——委托本地半区
        return local.planFor(recipientId);
    }

    @Override
    public void registerRoute(RealtimeRouteToken token) {
        local.registerRoute(token);
    }

    @Override
    public void renewRoute(PublicId recipientId, long sessionGeneration, java.time.Instant now,
                           java.time.Duration ttl) {
        local.renewRoute(recipientId, sessionGeneration, now, ttl);
    }

    @Override
    public Optional<RealtimeRouteToken> routeOf(PublicId recipientId) {
        return local.routeOf(recipientId);
    }

    /**
     * 无条件广播（调用前提：本地半区已未命中）。路由表是各副本本地内存——发送方无法知道
     * 收件人挂在哪台副本，因此"本地未命中即广播"，命中副本的订阅侧自行推送；全副本都未
     * 命中 = 收件人离线，广播空转无副作用。Redis 不可达时消息侧降级 OFFLINE_QUEUED、
     * 替换侧回 false（离线路径），绝不向上抛。
     */
    private Result tryFanout(Receipt receipt, boolean replacement) {
        try {
            redis.convertAndSend(CHANNEL, toJson(receipt, replacement));
        } catch (RedisConnectionFailureException unavailable) {
            metrics.wsRelayCrossInstance("failure");
            return new Result(Outcome.OFFLINE_QUEUED, null,
                    "跨副本扇出失败（Redis 不可达），已按离线队列处理");
        }
        metrics.wsRelayCrossInstance("success");
        return new Result(Outcome.ROUTED_REMOTE, null, null);
    }

    private static String toJson(Receipt receipt, boolean replacement) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("recipientId", receipt.recipientId().value());
        payload.put("conversationId", receipt.conversationId() == null ? null : receipt.conversationId().value());
        payload.put("messageId", receipt.messageId() == null ? null : receipt.messageId().value());
        payload.put("payloadText", receipt.payloadText());
        payload.put("eventId", receipt.eventId());
        payload.put("replacement", replacement);
        try {
            return MAPPER.writeValueAsString(payload);
        } catch (Exception ex) {
            throw new IllegalStateException("聊天扇出负载序列化失败", ex);
        }
    }

    /** 包级可见：订阅侧重建信封时的形状契约（与 {@link Payload} 字段一一对应）。 */
    static Payload toPayload(Receipt receipt, boolean replacement) {
        return new Payload(receipt.conversationId(), receipt.messageId(), receipt.eventId(),
                receipt.payloadText(), replacement);
    }
}
