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
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.security.V2Principal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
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
  *   <li><b>负载轻且无 PII</b>：{@code {"type":"admin.review.queue","tenantId":"101","contentId":"<uuid>"}}。
 *       手拼 JSON 而不注入 Jackson：三个值都是形状安全的（字符串 + UUID），且架构门禁
 *       明确禁止 web.sse 依赖 JsonMapper；明细始终以审核台接口为准，推送只说"该看了"。
 *       tenantId 按契约 TenantId 以十进制字符串传输——JS 侧 number 在 2^53 以上会静默失真。</li>
 *   <li><b>订阅上限（安全批次）</b>：每租户最多 {@value #MAX_SUBSCRIBERS_PER_TENANT} 条、
 *       每位管理员最多 {@value #MAX_SUBSCRIBERS_PER_PRINCIPAL} 条。此前无任何上限——任意管理角色
 *       可开无限长连接打满内存/文件句柄（每条 30 分钟、心跳 15s 扫全量）。超限按 429
 *       {@code RATE_LIMITED} 拒绝，前端退避重连。</li>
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

    /** 每租户订阅硬上限：正常管理端一屏开 <5 条，64 条已覆盖多标签页/多副本排查余量。 */
    static final int MAX_SUBSCRIBERS_PER_TENANT = 64;

    /** 每位管理员（按租户内 actorId）的订阅硬上限：5 个标签页仍可用，拒绝脚本无限开流。 */
    static final int MAX_SUBSCRIBERS_PER_PRINCIPAL = 5;

    private final Map<Long, Set<SseEmitter>> subscribers = new ConcurrentHashMap<>();
    /** 每 (租户, 管理员) 的在线订阅计数；与 subscribers 同步增删（synchronized(this)）。 */
    private final Map<PrincipalKey, Integer> principalSubscribers = new ConcurrentHashMap<>();
    /** emitter → 计数键：生命周期回调只知道 emitter，摘除时要能回减对应计数。 */
    private final Map<SseEmitter, PrincipalKey> emitterPrincipals = new ConcurrentHashMap<>();
    private final int maxSubscribersPerTenant;
    private final int maxSubscribersPerPrincipal;
    private final java.util.concurrent.Executor fanout;

    /** (租户, 管理员) 是计数键：同一管理员跨租户各算一份，租户隔离不被计数串味。
     *  tenantId 以字符串承载：交付层租户标识一律按契约 TenantId 的十进制字符串走。 */
    private record PrincipalKey(String tenantId, PublicId actorId) {
    }

    public AdminReviewNotificationHub() {
        this(boundedFanoutExecutor(), MAX_SUBSCRIBERS_PER_TENANT, MAX_SUBSCRIBERS_PER_PRINCIPAL);
    }

    /** 测试注入同步执行器用；生产用上有界队列的守护单线程。 */
    AdminReviewNotificationHub(java.util.concurrent.Executor fanout) {
        this(fanout, MAX_SUBSCRIBERS_PER_TENANT, MAX_SUBSCRIBERS_PER_PRINCIPAL);
    }

    /** 可编排上限的测试构造器：上限本身是回归断言对象，不能只靠常量。 */
    AdminReviewNotificationHub(java.util.concurrent.Executor fanout, int maxSubscribersPerTenant,
                               int maxSubscribersPerPrincipal) {
        this.fanout = Objects.requireNonNull(fanout, "fanout");
        if (maxSubscribersPerTenant < 1 || maxSubscribersPerPrincipal < 1) {
            throw new IllegalArgumentException("SSE 订阅上限必须 >= 1");
        }
        this.maxSubscribersPerTenant = maxSubscribersPerTenant;
        this.maxSubscribersPerPrincipal = maxSubscribersPerPrincipal;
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
        String payload = "{\"type\":\"admin.review.queue\",\"tenantId\":\"" + tenantId
                + "\",\"contentId\":\"" + contentId.value() + "\"}";
        for (SseEmitter emitter : targets) {
            try {
                emitter.send(SseEmitter.event().name(EVENT_NAME).data(payload));
            } catch (IOException | IllegalStateException ex) {
                // 客户端已断开/发送失败：摘除，重连由客户端退避完成。
                removeSubscriber(tenantId, emitter);
            }
        }
    }

    /**
     * 注册一个订阅（控制器在鉴权后调用）。返回的 emitter 交给 Spring 写响应；
     * 生命周期回调统一摘除，杜绝泄漏。挂上即回一条 {@code connected} 注释帧，
     * 前端以此确认通道可用（也把缓冲的首帧变成一次真实 flush）。
     *
     * <p>订阅上限：每租户 {@link #maxSubscribersPerTenant} 条、每位管理员
     * {@link #maxSubscribersPerPrincipal} 条；超限抛 429 {@code RATE_LIMITED}。
     * 管理员身份取自已验签的 SecurityContext（本方法由控制器在认证之后调用），
     * 不信任任何请求参数——否则"每管理员上限"会退化成"每请求参数上限"。
     */
    public SseEmitter subscribe(long tenantId) {
        PublicId principalId = currentPrincipalId();
        PrincipalKey principalKey = principalId == null ? null
                : new PrincipalKey(Long.toString(tenantId), principalId);
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MILLIS);
        synchronized (this) {
            Set<SseEmitter> targets = subscribers.computeIfAbsent(tenantId, key -> new CopyOnWriteArraySet<>());
            if (targets.size() >= maxSubscribersPerTenant) {
                throw ErrorCode.RATE_LIMITED.of("该学校的人工审核推送订阅数已达上限（"
                        + maxSubscribersPerTenant + "），请关闭多余的审核台标签页后重试");
            }
            if (principalKey != null) {
                int current = principalSubscribers.getOrDefault(principalKey, 0);
                if (current >= maxSubscribersPerPrincipal) {
                    throw ErrorCode.RATE_LIMITED.of("当前账号的推送订阅数已达上限（"
                            + maxSubscribersPerPrincipal + "），请关闭多余的审核台标签页后重试");
                }
                principalSubscribers.merge(principalKey, 1, Integer::sum);
            }
            targets.add(emitter);
            if (principalKey != null) {
                emitterPrincipals.put(emitter, principalKey);
            }
        }
        emitter.onCompletion(() -> removeSubscriber(tenantId, emitter));
        emitter.onTimeout(() -> removeSubscriber(tenantId, emitter));
        emitter.onError(ex -> removeSubscriber(tenantId, emitter));
        try {
            emitter.send(SseEmitter.event().comment("connected"));
        } catch (IOException ex) {
            removeSubscriber(tenantId, emitter);
        }
        return emitter;
    }

    /** 已验签主体（无请求态/未认证时为 null：单测直驱、健康检查等场景不应被计数误伤）。 */
    private static PublicId currentPrincipalId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication instanceof V2Principal principal ? principal.tenant().actorId() : null;
    }

    /** 摘除一个订阅并回减计数；重复摘除（complete 后 error 再回调）幂等。 */
    private synchronized void removeSubscriber(long tenantId, SseEmitter emitter) {
        Set<SseEmitter> targets = subscribers.get(tenantId);
        if (targets == null || !targets.remove(emitter)) {
            return;
        }
        PrincipalKey principalKey = emitterPrincipals.remove(emitter);
        if (principalKey != null) {
            principalSubscribers.computeIfPresent(principalKey,
                    (key, count) -> count <= 1 ? null : count - 1);
        }
        if (targets.isEmpty()) {
            subscribers.remove(tenantId, targets);
        }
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
                    // 死连接必须连同计数一起摘除，否则"每管理员上限"会被僵尸 emitter 占死。
                    removeSubscriber(entry.getKey(), emitter);
                }
            }
        }
    }

    /** 全量摘除（测试隔离用；生产进程生命周期内不需要）。 */
    void clearAll() {
        Set<Long> tenantIds = Set.copyOf(subscribers.keySet());
        for (Long tenantId : tenantIds) {
            Set<SseEmitter> targets = subscribers.get(tenantId);
            if (targets == null) {
                continue;
            }
            for (SseEmitter emitter : List.copyOf(targets)) {
                emitter.complete();
                removeSubscriber(tenantId, emitter);
            }
        }
        // 防御性收尾：完成回调异步时计数表也不能留脏键。
        principalSubscribers.clear();
        emitterPrincipals.clear();
    }

    /** 在线订阅数（按租户/按管理员），供观测与上限回归断言。 */
    int subscriberCount(long tenantId, PublicId principalId) {
        return principalSubscribers.getOrDefault(new PrincipalKey(Long.toString(tenantId), principalId), 0);
    }
}
