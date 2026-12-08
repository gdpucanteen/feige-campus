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
 * <p><b>跨实例路由由装饰器承担</b>：本类是每实例的本地半区，令牌属于其它实例时只返回
 * {@code OFFLINE_QUEUED}（调用方按离线路径落 {@code direct_message.delivered_at IS NULL}，
 * 由上线补发兜底）。生产多副本装配包一层 {@link RedisChatFanoutPublisher}：本地未命中即经
 * Redis pub/sub 广播，由连接所在副本的 {@link RedisChatFanoutSubscriber} 本地投递并补记
 * 投递事实；跨副本结果记 {@code feige_v2_ws_relay_cross_instance_total}。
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

        /**
         * @return true = 已写进活跃连接；false = 连接已死/写失败（D-B26-004）——投递层据此把
         *         本条按未送达登记补发，并拆除死会话让后续投递改走离线路径，绝不吞掉返回值。
         */
        boolean push(Payload payload);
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
            metrics.wsDeliveryDropped("no_session");
            return new Result(Outcome.OFFLINE_QUEUED, null, "收件人无有效会话，进入离线补发队列");
        }
        if (!token.instanceId().equals(selfInstanceId)) {
            // 跨实例转发待 rabbit 传输轮：当前按离线处理，让 DB 补发兜底，绝不谎报已转发。
            return new Result(Outcome.OFFLINE_QUEUED, token.instanceId(),
                    "跨实例转发待 rabbit 传输轮，已按离线队列处理");
        }
        Session session = sessions.get(key(receipt.recipientId()));
        if (session == null || !session.token().sameSessionAs(token)) {
            metrics.wsDeliveryDropped("session_gone");
            return new Result(Outcome.OFFLINE_QUEUED, null, "路由令牌指向本实例但会话已断开");
        }
        if (session.offer(payload(receipt, false))) {
            return new Result(Outcome.DELIVERED_LOCAL, null, null);
        }
        // 有界队列已满：宁可回退离线补发，也不阻塞调用方线程。
        metrics.wsDeliveryDropped("queue_full");
        return new Result(Outcome.BACKPRESSURE, null, "会话队列已满（慢消费者），已回退离线补发");
    }

    @Override
    public Outcome planFor(PublicId recipientId) {
        Objects.requireNonNull(recipientId, "recipientId");
        RealtimeRouteToken token = routes.get(key(recipientId));
        if (token == null || !token.activeAt(time.now())) {
            return Outcome.OFFLINE_QUEUED;
        }
        return token.instanceId().equals(selfInstanceId)
                ? Outcome.DELIVERED_LOCAL
                : Outcome.ROUTED_REMOTE;
    }

    @Override
    public synchronized void registerRoute(RealtimeRouteToken token) {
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
    public void renewRoute(PublicId recipientId, long sessionGeneration, java.time.Instant now,
                           java.time.Duration ttl) {
        Objects.requireNonNull(recipientId, "recipientId");
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(ttl, "ttl");
        routes.computeIfPresent(key(recipientId), (ignored, token) -> {
            // 只续"本副本、同代次、仍活跃"的令牌：陈旧代次（已断开）与远端令牌（无队列可投）
            // 都不是续期对象——幂等空操作，交给既有过期摘除路径。
            if (token.sessionGeneration() != sessionGeneration
                    || !token.instanceId().equals(selfInstanceId)
                    || !token.activeAt(now)) {
                return token;
            }
            return new RealtimeRouteToken(recipientId, token.instanceId(), sessionGeneration,
                    token.issuedAt(), now.plus(ttl));
        });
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
    public synchronized void registerSession(RealtimeRouteToken token, SessionSink sink) {
        Objects.requireNonNull(token, "token");
        Objects.requireNonNull(sink, "sink");
        if (!token.instanceId().equals(selfInstanceId)) {
            throw new IllegalArgumentException("只能在本实例上注册本地会话: " + token.instanceId());
        }
        String sessionKey = key(token.recipientId());
        Session previous = sessions.get(sessionKey);
        if (previous != null && previous.token().sessionGeneration() >= token.sessionGeneration()) return;
        // 顶替必须原子（fullaudit-20261006 D-FA-074）：断线重连风暴里同一收件人两条连接
        // 并发注册时，先到者的 close→put 与后到者交错会把先 put 的会话整个挤出 map 而
        // 没人 close——泄漏一条永久阻塞在 take() 上的消费线程。compute 把
        // "关旧 + 建新 + 落位"锁进同一个 map 桶，竞态在结构上消失。
        sessions.compute(sessionKey, (ignored, existing) -> {
            if (existing != null) {
                existing.close();
            }
            Session session = new Session(token, sink, queueCapacity, threadSequence.incrementAndGet());
            session.start();
            return session;
        });
        routes.put(sessionKey, token);
        metrics.wsOnlineSessions(sessions.size());
    }

    /** 断开清理：会话与路由一起摘除；令牌不匹配说明是陈旧连接的迟暮注销，忽略。 */
    public synchronized void unregister(PublicId recipientId, long sessionGeneration) {
        Session session = sessions.get(key(recipientId));
        if (session == null || session.token().sessionGeneration() != sessionGeneration) {
            return;
        }
        routes.computeIfPresent(key(recipientId), (unused, latest) ->
                latest.sameSessionAs(session.token()) ? null : latest);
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

    /**
     * 登记"写失败/停机丢弃 → 未送达补发"的回调（D-B26-004）：由装配层接回消息域的
     * {@code recordUndelivered} 口径。不设回调时行为退回旧版（消息仅在历史表），但不抛错。
     */
    public void onUndelivered(java.util.function.Consumer<RealtimeDeliveryPort.Receipt> listener) {
        this.undeliveredListener = Objects.requireNonNull(listener, "listener");
    }

    public void onDelivered(java.util.function.Consumer<Receipt> listener) {
        deliveredListener = Objects.requireNonNull(listener);
    }

    private volatile java.util.function.Consumer<Receipt> deliveredListener;
    private volatile java.util.function.Consumer<RealtimeDeliveryPort.Receipt> undeliveredListener;

    private static String key(PublicId recipientId) {
        return recipientId.value().toLowerCase(Locale.ROOT);
    }

    /** 单个收件人的本地会话：有界队列 + 专用守护线程，慢消费者永远阻塞不了别人。 */
    private final class Session {

        private final RealtimeRouteToken token;
        private final SessionSink sink;
        private final BlockingQueue<QueuedPayload> queue;
        private final Thread worker;
        // 入队/处理计数：队列 size() 归零只说明元素被 take 走，不代表 sink.push 已返回。
        // 测试与诊断要的"已投递完成"必须按这两个计数判，不能看队列长度。
        private final AtomicLong enqueued = new AtomicLong();
        private final AtomicLong handled = new AtomicLong();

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
            boolean accepted = queue.offer(new QueuedPayload(payload, time.now()));
            if (accepted) {
                enqueued.incrementAndGet();
            }
            return accepted;
        }

        boolean drained() {
            return handled.get() >= enqueued.get();
        }

        void close() {
            worker.interrupt();
            try {
                worker.join(TimeUnit.SECONDS.toMillis(DRAIN_SHUTDOWN_SECONDS));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            // 停机/顶替后的队列残留：逐条转未送达登记，绝不静默丢弃（D-B26-004）。
            flushUndeliveredRemainder();
        }

        private void flushUndeliveredRemainder() {
            QueuedPayload leftover;
            while ((leftover = queue.poll()) != null) {
                markUndelivered(leftover);
            }
        }

    private void drain() {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                QueuedPayload queued = queue.take();
                boolean written;
                try {
                    written = sink.push(queued.payload());
                } catch (RealtimeDeliveryPort.ProjectionRejected rejected) {
                    metrics.wsDeliveryDropped("projection_rejected");
                    handled.incrementAndGet();
                    continue;
                } catch (RuntimeException failedWrite) {
                    written = false;
                }
                if (written) {
                    if (!queued.payload().replacement() && sessions.get(key(token.recipientId())) == this) {
                        notifyListener(queued, deliveredListener);
                    }
                    metrics.wsDelivery("realtime", java.time.Duration.between(queued.enqueuedAt(), time.now()));
                    handled.incrementAndGet();
                    continue;
                }
                // 写失败（D-B26-004）：连接已死。本条按未送达登记（转离线补发口径），并立即
                // 拆除死会话——后续 deliver() 因此改走 OFFLINE_QUEUED，收件人上线后由补发兜底。
                // 就地冲刷队列残留（不能调 close()：worker.join 自己会空等停机窗口）。
                markUndelivered(queued);
                handled.incrementAndGet();
                teardownDeadSession();
                flushUndeliveredRemainder();
                return;
            }
        } catch (InterruptedException closed) {
            Thread.currentThread().interrupt();
        }
    }

    /** 写失败/停机丢弃的统一出口：能重建 Receipt 时回调补发登记方；回调绝不向上抛。 */
    private void markUndelivered(QueuedPayload queued) {
        notifyListener(queued, undeliveredListener);
    }

    private void notifyListener(QueuedPayload queued, java.util.function.Consumer<Receipt> listener) {
        if (listener == null) {
            return;
        }
        try {
            listener.accept(new RealtimeDeliveryPort.Receipt(token.recipientId(),
                    queued.payload().conversationId(), queued.payload().messageId(),
                    queued.payload().payloadText(), queued.payload().eventId()));
        } catch (RuntimeException listenerFailed) {
            // 补发登记失败不得反噬投递线程/停机流程：消息仍在历史表，可由下次进会话兜底。
        }
    }

    /** 消费线程就地拆除死会话：路由与会话一起摘除（与 unregister 同一清理口径）。 */
    private void teardownDeadSession() {
        routes.remove(key(token.recipientId()), token);
        sessions.remove(key(token.recipientId()), this);
        metrics.wsOnlineSessions(sessions.size());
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
        while (true) {
            Session session = sessions.get(key(recipientId));
            // 会话已拆（写失败自拆或注销）：没有待投递对象，按排空处理。
            if (session == null || session.drained()) {
                return true;
            }
            if (System.currentTimeMillis() > deadline) {
                return false;
            }
            Thread.sleep(5);
        }
    }
}
