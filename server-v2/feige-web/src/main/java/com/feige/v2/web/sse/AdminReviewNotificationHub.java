package com.feige.v2.web.sse;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import com.feige.v2.content.port.ReviewQueueAlertPort;
import com.feige.v2.kernel.id.PublicId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 管理端人工审核队列推送的 SSE 扇出枢纽（V82 人工审核推送）。
 *
 * <p><b>为什么是 SSE 而不是复用聊天 WebSocket</b>：{@code com.feige.v2.web.ws} 是聊天专用通道
 * （握手子协议、chat.send 帧协议、ChatSessionGateway 私信会话网关深度耦合），给管理端通知
 * 挤进去意味着改聊天协议与握手拦截器——侵入面远大于收益。仓库已有 SSE 先例
 * （AI 流式回合，{@code SseEmitter} + 契约 text/event-stream 响应），且架构门禁的 web 白名单
 * 里 {@code com.feige.v2.web.sse} 本就是预留包，本类与控制器落在这里。
 *
 * <p>形态与边界：
 * <ul>
 *   <li><b>按租户内存扇出</b>：{@code tenantId → 该租户在线管理员的 emitter 集}。多副本部署下
 *       事件只送达连在<b>处理副本</b>上的管理员（其余副本靠前端轮询兜底）——per-replica only，
 *       staging 单副本基线下成立，是多副本前必须补 Redis 广播的已知限制；</li>
 *   <li><b>有界队列、尽力而为</b>：扇出走单线程执行器（有界 256，饱和即丢弃本条）。
 *       推送是旁路信号，队列事实已在库、管理端有轮询兜底，丢一条只是提醒迟到；
 *       绝不允许慢客户端把发布请求线程拖住，所以发送永远不在调用方线程上发生；</li>
 *   <li><b>心跳</b>：每 15s 给所有 emitter 写一条 SSE 注释帧（`: ping`），穿过 Nginx
 *       {@code proxy_read_timeout}（默认 60s），空闲流不被代理掐断；</li>
 *   <li><b>负载轻且无 PII</b>：{@code {"type":"admin.review.queue","tenantId":101,"contentId":"<uuid>"}}。
 *       手拼 JSON 而不注入 Jackson：三个值都是形状安全的（数字 + UUID），且架构门禁
 *       明确禁止 web.sse 依赖 JsonMapper；明细始终以审核台接口为准，推送只说"该看了"。</li>
 * </ul>
 */
@Component
public class AdminReviewNotificationHub implements ReviewQueueAlertPort {

    private static final Logger log = LoggerFactory.getLogger(AdminReviewNotificationHub.class);

    /** SSE 事件名；前端按事件名分发，收到即重拉概况队列计数。 */
    static final String EVENT_NAME = "review-queue";

    /** 订阅超时：服务端主动收线让客户端走重连（指数退避），不依赖代理掐连接。 */
    private static final long STREAM_TIMEOUT_MILLIS = 30 * 60 * 1000L;

    /** 扇出执行器的有界队列上限：饱和丢弃（尽力而为语义），不堆积、不反压发布方。 */
    private static final int FANOUT_QUEUE_CAPACITY = 256;

    private final Map<Long, Set<SseEmitter>> subscribers = new ConcurrentHashMap<>();
    private final java.util.concurrent.Executor fanout;

    public AdminReviewNotificationHub() {
        this(boundedFanoutExecutor());
    }

    /** 测试注入同步执行器用；生产用上有界队列的守护单线程。 */
    AdminReviewNotificationHub(java.util.concurrent.Executor fanout) {
        this.fanout = Objects.requireNonNull(fanout, "fanout");
    }

    private static ThreadPoolExecutor boundedFanoutExecutor() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 60L, TimeUnit.SECONDS,
                new java.util.concurrent.ArrayBlockingQueue<>(FANOUT_QUEUE_CAPACITY),
                task -> {
                    Thread thread = new Thread(task, "admin-review-sse-fanout");
                    thread.setDaemon(true);
                    return thread;
                },
                // 饱和即丢：推送是提醒不是事实，队列在库里，轮询兜底。
                new ThreadPoolExecutor.DiscardPolicy());
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    /** 完成实现（V82）：内容落入人工审核队列后的扇出通知。失败自吞，绝不向上抛。 */
    @Override
    public void contentEnteredHumanReview(long tenantId, PublicId contentId) {
        try {
            fanout.execute(() -> broadcast(tenantId, contentId));
        } catch (RejectedExecutionException ignored) {
            // 执行器已关闭：进程在收尾，推送没有意义了。
        }
    }

    /** 同步扇出（包内可见，测试直驱）：给该租户全部在线管理员发一条事件。 */
    void broadcast(long tenantId, PublicId contentId) {
        Set<SseEmitter> targets = subscribers.get(tenantId);
        if (targets == null || targets.isEmpty()) {
            return;
        }
        String payload = "{\"type\":\"admin.review.queue\",\"tenantId\":" + tenantId
                + ",\"contentId\":\"" + contentId.value() + "\"}";
        for (SseEmitter emitter : targets) {
            try {
                emitter.send(SseEmitter.event().name(EVENT_NAME).data(payload));
            } catch (IOException | IllegalStateException ex) {
                // 客户端已断开/发送失败：摘除，重连由客户端退避完成。
                targets.remove(emitter);
            }
        }
    }

    /**
     * 注册一个订阅（控制器在鉴权后调用）。返回的 emitter 交给 Spring 写响应；
     * 生命周期回调统一摘除，杜绝泄漏。挂上即回一条 {@code connected} 注释帧，
     * 前端以此确认通道可用（也把缓冲的首帧变成一次真实 flush）。
     */
    public SseEmitter subscribe(long tenantId) {
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MILLIS);
        Set<SseEmitter> targets = subscribers.computeIfAbsent(tenantId, key -> new CopyOnWriteArraySet<>());
        targets.add(emitter);
        emitter.onCompletion(() -> targets.remove(emitter));
        emitter.onTimeout(() -> targets.remove(emitter));
        emitter.onError(ex -> targets.remove(emitter));
        try {
            emitter.send(SseEmitter.event().comment("connected"));
        } catch (IOException ex) {
            targets.remove(emitter);
        }
        return emitter;
    }

    /** 在线订阅数（观测用，测试断言用）。 */
    int subscriberCount(long tenantId) {
        return subscribers.getOrDefault(tenantId, Set.of()).size();
    }

    /** 心跳：注释帧不产生前端事件，只保活 TCP/代理链路。 */
    @Scheduled(fixedDelay = 15_000L)
    public void heartbeat() {
        for (Map.Entry<Long, Set<SseEmitter>> entry : subscribers.entrySet()) {
            for (SseEmitter emitter : entry.getValue()) {
                try {
                    emitter.send(SseEmitter.event().comment("ping"));
                } catch (IOException | IllegalStateException ex) {
                    entry.getValue().remove(emitter);
                }
            }
        }
    }

    /** 全量摘除（测试隔离用；生产进程生命周期内不需要）。 */
    void clearAll() {
        Set<Long> tenantIds = Set.copyOf(subscribers.keySet());
        for (Long tenantId : tenantIds) {
            Set<SseEmitter> targets = subscribers.remove(tenantId);
            if (targets != null) {
                for (SseEmitter emitter : List.copyOf(targets)) {
                    emitter.complete();
                }
            }
        }
    }
}
