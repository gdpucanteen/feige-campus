package com.feige.v2.infrastructure.realtime;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.domain.RealtimeRouteToken;
import com.feige.v2.social.port.RealtimeDeliveryPort;

/**
 * {@link RealtimeDeliveryPort} 的进程内生产适配器：单实例部署（或作为每实例的本地半区）。
 *
 * <p>线程模型：每个已注册的本地会话持有<b>有界队列</b>（默认 128，构造可调）与一个专用守护
 * 线程，投递只是 {@code offer} 入队——慢消费者把队列塞满后，后续投递立即退回离线路径，
 * 绝不让一条慢连接拖住调用方线程（端口契约：端口的职责只是路由，没有权限补救能力）。
 * 消费端通过 {@link SessionSink#push(Payload)} 收到信封（正文必须已过访问判定）。
 *
 * <p><b>跨实例路由待 rabbit 传输轮</b>：令牌属于其它实例时，本适配器没有转发通道，
 * 返回 {@code OFFLINE_QUEUED} 并写明原因（调用方按离线路径落
 * {@code direct_message.delivered_at IS NULL}，由上线补发兜底），同时保留
 * {@code ROUTED_REMOTE} 语义给未来的 rabbit 转发实现，届时只改本类一处。
 *
 * <p>生命周期：{@code registerSession} 以"最新代次为准"覆盖旧会话并停掉旧线程；
 * {@code unregister} 在断开时清理路由与队列；实现 {@link AutoCloseable} 供装配层停机调用。
 */
public final class InMemoryRealtimeDelivery implements RealtimeDeliveryPort, AutoCloseable {

    /** 投递给连接的信封：{@code replacement=true} 表示撤回占位替换（客户端按 messageId 幂等渲染）。 */
    public record Payload(PublicId conversationId, PublicId messageId, String eventId, String payloadText,
                          boolean replacement) {
    }

    /** WS/SSE 连接侧的出口：实现方必须把 payload 写进该收件人的连接。 */
    public interface SessionSink {

        void push(Payload payload);
    }

    private static final int DEFAULT_QUEUE_CAPACITY = 128;
    private static final long DRAIN_SHUTDOWN_SECONDS = 5;

    private final PublicId selfInstanceId;
    private final TimeProvider time;
    private final int queueCapacity;
    private final V2Metrics metrics;

    private final ConcurrentHashMap<String, RealtimeRouteToken> routes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();
    private final AtomicLong threadSequence = new AtomicLong();

    public InMemoryRealtimeDelivery(PublicId selfInstanceId, TimeProvider time) {
        this(selfInstanceId, time, DEFAULT_QUEUE_CAPACITY, V2Metrics.noop());
    }

    /** 本实例的实例标识：会话网关桥（WS 接入侧）签发路由令牌时必须带上它。 */
    public PublicId instanceId() {
        return selfInstanceId;
    }

    public InMemoryRealtimeDelivery(PublicId selfInstanceId, TimeProvider time, int queueCapacity) {
        this(selfInstanceId, time, queueCapacity, V2Metrics.noop());
    }

    public InMemoryRealtimeDelivery(PublicId selfInstanceId, TimeProvider time, int queueCapacity,
                                    V2Metrics metrics) {
        this.selfInstanceId = Objects.requireNonNull(selfInstanceId, "selfInstanceId");
        this.time = Objects.requireNonNull(time, "time");
        if (queueCapacity < 1) {
            throw new IllegalArgumentException("会话队列容量必须 >= 1");
        }
        this.queueCapacity = queueCapacity;
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    // ------------------------------------------------------------------ 端口

    @Override
    public Result deliver(Receipt receipt) {
        Objects.requireNonNull(receipt, "receipt");
        RealtimeRouteToken token = routes.get(key(receipt.recipientId()));
        if (token == null || !token.activeAt(time.now())) {
            if (token != null) {
                // 过期令牌立即摘除，避免后续投递继续打到已死的会话上。
                routes.remove(key(receipt.recipientId()), token);
            }
            return new Result(Outcome.OFFLINE_QUEUED, null, "收件人无有效会话，进入离线补发队列");
        }
        if (!token.instanceId().equals(selfInstanceId)) {
            // 跨实例转发待 rabbit 传输轮：当前按离线处理，让 DB 补发兜底，绝不谎报已转发。
            return new Result(Outcome.OFFLINE_QUEUED, token.instanceId(),
                    "跨实例转发待 rabbit 传输轮，已按离线队列处理");
        }
        Session session = sessions.get(key(receipt.recipientId()));
        if (session == null || !session.token().sameSessionAs(token)) {
            return new Result(Outcome.OFFLINE_QUEUED, null, "路由令牌指向本实例但会话已断开");
        }
        if (session.offer(payload(receipt, false))) {
            return new Result(Outcome.DELIVERED_LOCAL, null, null);
        }
        // 有界队列已满：宁可回退离线补发，也不阻塞调用方线程。
        return new Result(Outcome.OFFLINE_QUEUED, null, "会话队列已满（慢消费者），已回退离线补发");
    }

    @Override
    public void registerRoute(RealtimeRouteToken token) {
        Objects.requireNonNull(token, "token");
        if (!token.instanceId().equals(selfInstanceId)) {
            // 用户迁往其它实例：本地的会话与队列立即清理，路由只保留转发所需的令牌。
            closeSession(token.recipientId());
            routes.put(key(token.recipientId()), token);
            return;
        }
        Session existing = sessions.get(key(token.recipientId()));
        if (existing != null && existing.token().sameSessionAs(token)) {
            // 同一会话刷新令牌（续期）：保留队列与消费线程。
            routes.put(key(token.recipientId()), token);
            return;
        }
        throw new IllegalStateException("本实例令牌必须经 registerSession 注册（需要投递出口）");
    }

    @Override
    public Optional<RealtimeRouteToken> routeOf(PublicId recipientId) {
        Objects.requireNonNull(recipientId, "recipientId");
        return Optional.ofNullable(routes.get(key(recipientId)));
    }

    @Override
    public boolean replaceDelivered(Receipt receipt) {
        Objects.requireNonNull(receipt, "receipt");
        Session session = sessions.get(key(receipt.recipientId()));
        if (session == null) {
            return false;
        }
        return session.offer(payload(receipt, true));
    }

    // ------------------------------------------------------------------ 会话管理（WS 网关专用）

    /**
     * 注册本地会话：路由令牌 + 投递出口一并登记；同一收件人的旧会话立即被顶替
     * （最新代次为准），旧消费线程在优雅停机窗口内退出。
     */
    public void registerSession(RealtimeRouteToken token, SessionSink sink) {
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(sink, "sink");
        if (!token.instanceId().equals(selfInstanceId)) {
            throw new IllegalArgumentException("只能在本实例上注册本地会话: " + token.instanceId());
        }
        closeSession(token.recipientId());
        Session session = new Session(token, sink, queueCapacity, threadSequence.incrementAndGet());
        session.start();
        sessions.put(key(token.recipientId()), session);
        routes.put(key(token.recipientId()), token);
        metrics.wsOnlineSessions(sessions.size());
    }

    /** 断开清理：会话与路由一起摘除；令牌不匹配说明是陈旧连接的迟暮注销，忽略。 */
    public void unregister(PublicId recipientId, long sessionGeneration) {
        Session session = sessions.get(key(recipientId));
        if (session == null || session.token().sessionGeneration() != sessionGeneration) {
            return;
        }
        routes.remove(key(recipientId), session.token());
        sessions.remove(key(recipientId), session);
        session.close();
        metrics.wsOnlineSessions(sessions.size());
    }

    private void closeSession(PublicId recipientId) {
        Session existing = sessions.remove(key(recipientId));
        if (existing != null) {
            existing.close();
            metrics.wsOnlineSessions(sessions.size());
        }
    }

    @Override
    public void close() {
        for (Session session : List.copyOf(sessions.values())) {
            session.close();
        }
        sessions.clear();
        routes.clear();
        metrics.wsOnlineSessions(0);
    }

    /** 供装配层健康检查/测试：当前活跃的本地会话数。 */
    public int localSessionCount() {
        return sessions.size();
    }

    // ------------------------------------------------------------------ 内部

    private static Payload payload(Receipt receipt, boolean replacement) {
        return new Payload(receipt.conversationId(), receipt.messageId(), receipt.eventId(), receipt.payloadText(),
                replacement);
    }

    private static String key(PublicId recipientId) {
        return recipientId.value().toLowerCase(Locale.ROOT);
    }

    /** 单个收件人的本地会话：有界队列 + 专用守护线程，慢消费者永远阻塞不了别人。 */
    private final class Session {

        private final RealtimeRouteToken token;
        private final SessionSink sink;
        private final BlockingQueue<QueuedPayload> queue;
        private final Thread worker;

        private Session(RealtimeRouteToken token, SessionSink sink, int capacity, long sequence) {
            this.token = token;
            this.sink = sink;
            this.queue = new ArrayBlockingQueue<>(capacity);
            this.worker = new Thread(this::drain, "social-realtime-" + sequence);
            this.worker.setDaemon(true);
        }

        void start() {
            worker.start();
        }

        boolean offer(Payload payload) {
            return queue.offer(new QueuedPayload(payload, time.now()));
        }

        void close() {
            worker.interrupt();
            try {
                worker.join(TimeUnit.SECONDS.toMillis(DRAIN_SHUTDOWN_SECONDS));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }

        private void drain() {
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    QueuedPayload queued = queue.take();
                    sink.push(queued.payload());
                    metrics.wsDelivery("realtime", java.time.Duration.between(queued.enqueuedAt(), time.now()));
                }
            } catch (InterruptedException closed) {
                Thread.currentThread().interrupt();
            }
        }

        RealtimeRouteToken token() {
            return token;
        }
    }

    private record QueuedPayload(Payload payload, java.time.Instant enqueuedAt) { }

    /** 供测试观察队列堆积：仅供同包测试与诊断使用。 */
    int pendingFor(PublicId recipientId) {
        Session session = sessions.get(key(recipientId));
        return session == null ? 0 : session.queue.size();
    }

    /** 供测试驱散队列：等待消费线程清空（最多 maxWaitMillis）。 */
    boolean awaitDrained(PublicId recipientId, long maxWaitMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + maxWaitMillis;
        while (pendingFor(recipientId) > 0) {
            if (System.currentTimeMillis() > deadline) {
                return false;
            }
            Thread.sleep(5);
        }
        return true;
    }
}
