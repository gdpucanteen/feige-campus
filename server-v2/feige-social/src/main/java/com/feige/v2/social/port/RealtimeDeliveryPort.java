package com.feige.v2.social.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.RealtimeRouteToken;

/**
 * 实时投递端口（WebSocket / SSE 网关）。
 *
 * <p>硬约束：{@code payloadText} 必须是<b>已经过访问判定</b>的文本。端口的职责只是路由与落离线队列，
 * 它没有权限概念，也无法补救调用方漏掉的判定。
 *
 * <p>路由规则：先查收件人当前会话令牌；令牌属于本实例→本地投递；属于其他实例→按 instanceId 转发；
 * 无有效令牌→进离线队列，等 {@code flushUndelivered} 或客户端上线补发。
 */
public interface RealtimeDeliveryPort {

    /** 结果：本地已写连接 / 已转发到其他实例 / 进入离线队列。 */
    enum Outcome {
        DELIVERED_LOCAL, ROUTED_REMOTE, OFFLINE_QUEUED, NO_SESSION, BACKPRESSURE
    }

    /** 仅此帧未能通过当前会话的安全投影，连接仍可接受后续帧。 */
    final class ProjectionRejected extends RuntimeException {
        public ProjectionRejected() {
            super("socket projection unavailable");
        }
    }

    Result deliver(Receipt receipt);

    /**
     * 发送时刻的投递计划（IM 打磨 2026-10-24 R-1 如实化）：收件人当前路由的归属——
     * 本副本连接 → {@code DELIVERED_LOCAL}；其它副本 → {@code ROUTED_REMOTE}；
     * 无有效路由 → {@code OFFLINE_QUEUED}。实现方只读路由事实，不做任何投递动作。
     */
    Outcome planFor(PublicId recipientId);

    /** 注册/刷新收件人的路由令牌；同一用户重复注册以最新代次为准。 */
    void registerRoute(RealtimeRouteToken token);

    /**
     * 路由续期（IM 打磨 2026-10-24 E2）：同一代次的令牌过期点顺延到 now + ttl——
     * 连接存活本身即路由活性的证明（客户端 ping 每 30s 一跳），不该让 24h 令牌先过期
     * 把活连接打成离线。仅命中"本副本、同代次"的令牌时续期；无路由/代次不匹配为幂等空操作。
     * {@code ttl} 由调用方传入（与签发侧同一运营参数）。
     */
    void renewRoute(PublicId recipientId, long sessionGeneration, java.time.Instant now,
                    java.time.Duration ttl);

    Optional<RealtimeRouteToken> routeOf(PublicId recipientId);

    /** 撤回需要在已投递的连接上同步替换占位文案；返回 false 表示离线，由补发时统一处理。 */
    boolean replaceDelivered(Receipt receipt);

    /** @param routedTo 实际投递到的实例 ID（本地投递时为 null） */
    record Result(Outcome outcome, PublicId routedTo, String reason) {
    }

    /** @param messageId 用于让客户端做幂等渲染；重复推送不得显示两条 */
    record Receipt(PublicId recipientId, PublicId conversationId, PublicId messageId, String payloadText,
                   String eventId) {
    }
}
