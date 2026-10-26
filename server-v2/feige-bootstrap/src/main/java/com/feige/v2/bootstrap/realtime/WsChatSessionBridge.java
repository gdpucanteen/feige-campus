package com.feige.v2.bootstrap.realtime;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

import com.feige.v2.infrastructure.realtime.InMemoryRealtimeDelivery;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.domain.RealtimeRouteToken;
import com.feige.v2.web.ws.ChatSessionGateway;

/**
 * WS 会话网关桥（审计遗留项 A-3 的收口）：把 {@link ChatWebSocketHandler} 依赖的
 * {@link ChatSessionGateway}（连接侧：连上来的登记）一行适配到
 * {@link InMemoryRealtimeDelivery}（投递侧：发出去的路由）的
 * {@code registerSession}/{@code unregister} 上。
 *
 * <p>两个端口隔开的理由见 ChatSessionGateway javadoc——"发消息的人"与"连上来的人"
 * 面向不同的端口；本类是二者唯一的事实连接点：注册时签发本实例的路由令牌
 * （实例标识取投递适配器自己的 {@code instanceId()}，令牌属于本实例投递才能命中），
 * 代次由本桥单调递增签发，断开按代次配对注销（陈旧代次的迟到注销被投递侧忽略）。
 * 之后 {@code RealtimeDeliveryPort.deliver} 的本地半区才能真正命中连接，
 * 未装配本桥时 WS 连接以 1013 拒绝（fail-closed，绝不假装在线）。
 *
 * <p>令牌 TTL（{@code feige.v2.realtime.route-ttl}，默认 24h）覆盖的是"连接还开着、
 * 令牌先过期"的漂移：过期后投递诚实退回离线补发路径，客户端下次重连自愈——
 * 长连接的令牌续期归 WS 网关的后续增强，不在本桥造假。
 */
public final class WsChatSessionBridge implements ChatSessionGateway {

    private final InMemoryRealtimeDelivery delivery;
    private final TimeProvider time;
    private final Duration tokenTtl;
    private final AtomicLong generations = new AtomicLong();

    public WsChatSessionBridge(InMemoryRealtimeDelivery delivery, TimeProvider time, Duration tokenTtl) {
        this.delivery = Objects.requireNonNull(delivery, "delivery");
        this.time = Objects.requireNonNull(time, "time");
        Objects.requireNonNull(tokenTtl, "tokenTtl");
        if (tokenTtl.isZero() || tokenTtl.isNegative()) {
            throw new IllegalArgumentException("路由令牌 TTL 必须为正时长");
        }
        this.tokenTtl = tokenTtl;
    }

    @Override
    public long registerSession(PublicId recipientId, ChatFrameSink sink) {
        Objects.requireNonNull(recipientId, "recipientId");
        Objects.requireNonNull(sink, "sink");
        long generation = generations.incrementAndGet();
        Instant now = time.now();
        delivery.registerSession(
                new RealtimeRouteToken(recipientId, delivery.instanceId(), generation, now,
                        now.plus(tokenTtl)),
                payload -> sink.push(payload.payloadText(), payload.eventId()));
        return generation;
    }

    @Override
    public void unregisterSession(PublicId recipientId, long sessionGeneration) {
        delivery.unregister(recipientId, sessionGeneration);
    }

    /** 路由续期（IM 打磨 2026-10-24 E2）：同代次顺延令牌过期点；投递侧对不匹配代次是幂等空操作。 */
    @Override
    public void renewSession(PublicId recipientId, long sessionGeneration) {
        delivery.renewRoute(recipientId, sessionGeneration, time.now(), tokenTtl);
    }
}
