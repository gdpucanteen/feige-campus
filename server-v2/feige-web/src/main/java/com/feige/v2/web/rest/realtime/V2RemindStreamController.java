package com.feige.v2.web.rest.realtime;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 提醒 SSE 通道（契约 {@code GET /api/v2/sse/remind}，事件体 =
 * {@code events/notification.yaml} 的 {@code ReminderStreamEvent}）。
 *
 * <p>职责划分：本类管<b>连接与线格式</b>——每帧以 SSE {@code id:} 承载 eventId
 * （客户端断线重连按 {@code Last-Event-ID} 续推）、{@code event:} 承载类型、
 * 同连接重复 eventId 去重（传输层重复投递不得渲染两条）、带 eventId 的
 * {@code heartbeat} 心跳保活。事件来源、断线回放与租户过滤在
 * {@link ReminderStreamPort} 实现方（事件传输轮装配；端口未装配时 fail-closed 503，
 * 绝不假装通道可用）。
 */
@Controller
@RequestMapping("/api/v2/sse")
public class V2RemindStreamController {

    private static final Logger log = LoggerFactory.getLogger(V2RemindStreamController.class);

    private static final long DEFAULT_HEARTBEAT_MILLIS = 15_000L;
    private static final long DEFAULT_STREAM_TIMEOUT_MILLIS = 30 * 60_000L;

    private final ObjectProvider<ReminderStreamPort> stream;
    private final ScheduledExecutorService heartbeatScheduler;
    private final long heartbeatMillis;
    private final long streamTimeoutMillis;

    /**
     * 生产构造器：创建专用的守护心跳线程。心跳是 SSE 通道的存活信号（代理/客户端按它判活），
     * 测试构造器注入替身调度器以便逐帧驱动，但生产路径绝不许 null——那等于通道静默没有心跳。
     */
    @org.springframework.beans.factory.annotation.Autowired
    public V2RemindStreamController(ObjectProvider<ReminderStreamPort> stream) {
        this(stream, java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "v2-remind-heartbeat");
            thread.setDaemon(true);
            return thread;
        }), DEFAULT_HEARTBEAT_MILLIS, DEFAULT_STREAM_TIMEOUT_MILLIS);
    }

    V2RemindStreamController(ObjectProvider<ReminderStreamPort> stream,
                             ScheduledExecutorService heartbeatScheduler, long heartbeatMillis,
                             long streamTimeoutMillis) {
        this.stream = stream;
        this.heartbeatScheduler = heartbeatScheduler;
        this.heartbeatMillis = heartbeatMillis;
        this.streamTimeoutMillis = streamTimeoutMillis;
    }

    @PreDestroy
    void shutdownScheduler() {
        if (heartbeatScheduler != null) {
            heartbeatScheduler.shutdownNow();
        }
    }

    /**
     * 刻意不声明 {@code produces = text/event-stream}（声明后异常解析的响应媒体类型被钉死），
     * 且同步段的 {@code V2Exception} 经 {@code ErrorEnvelopeWriter} 直接写契约信封——流式客户端的
     * Accept 钉在 text/event-stream 上，交给 advice 协商只会把契约的 400/503 折腾成 5xx
     * （与 {@code V2AiController#streamMessage} 同一口径；401 仍由认证过滤器在最前面拒绝）。
     * 成功路径的 content-type 由 {@link SseEmitter} 自身强制为 text/event-stream。
     */
    @GetMapping("/remind")
    public SseEmitter remind(@RequestHeader(name = "Last-Event-ID", required = false) String lastEventId,
                             HttpServletRequest request,
                             jakarta.servlet.http.HttpServletResponse response) {
        ActiveTenant tenant;
        String resumeFrom;
        ReminderStreamPort port;
        try {
            tenant = V2Requests.tenant(request);
            resumeFrom = null;
            if (lastEventId != null && !lastEventId.isBlank()) {
                resumeFrom = lastEventId.trim();
                if (!PublicId.isValid(resumeFrom)) {
                    throw ErrorCode.VALIDATION_FAILED.of("Last-Event-ID 必须是 UUIDv7");
                }
            }
            port = stream.getIfAvailable();
            if (port == null) {
                throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("提醒 SSE 通道未装配");
            }
        } catch (V2Exception ex) {
            writeErrorEnvelope(response, request, ex);
            return null;
        }
        return openStream(port, tenant, resumeFrom);
    }

    /** 信封写出集中在 {@code ErrorEnvelopeWriter}（advice 够不到的出口共用），不在此拼 JSON。 */
    private static void writeErrorEnvelope(jakarta.servlet.http.HttpServletResponse response,
                                           HttpServletRequest request, V2Exception ex) {
        com.feige.v2.web.error.ErrorEnvelopeWriter.write(response, ex.errorCode(), ex.detail(),
                TraceIdFilter.of(request));
    }

    /** 连接生命周期 + 线格式（包内可入，测试直接驱动端口监听器）。 */
    SseEmitter openStream(ReminderStreamPort port, ActiveTenant tenant, String lastEventId) {
        SseEmitter emitter = new SseEmitter(streamTimeoutMillis);
        Set<String> seenEventIds = ConcurrentHashMap.newKeySet();
        AtomicBoolean finished = new AtomicBoolean();
        ReminderStreamPort.ReminderSubscription[] subscription =
                new ReminderStreamPort.ReminderSubscription[1];
        ScheduledFuture<?>[] heartbeat = new ScheduledFuture<?>[1];

        Runnable finish = () -> {
            if (!finished.compareAndSet(false, true)) {
                return;
            }
            if (heartbeat[0] != null) {
                heartbeat[0].cancel(false);
            }
            if (subscription[0] != null) {
                subscription[0].close();
            }
            try {
                emitter.complete();
            } catch (RuntimeException ignored) {
                // complete 对已终止的响应可能再抛：收流目标已达成
            }
        };

        ReminderStreamPort.ReminderListener listener = new ReminderStreamPort.ReminderListener() {
            @Override
            public void onEvent(ReminderStreamPort.ReminderStreamEvent event) {
                if (finished.get() || !seenEventIds.add(event.eventId())) {
                    // 关流后的迟到投递、以及传输层重复投递，都必须安静丢弃
                    return;
                }
                try {
                    send(emitter, event.type(), frame(event.type(), event.eventId(), event.occurredAt()));
                } catch (IOException | RuntimeException ex) {
                    log.warn("remind sse 投递失败 actor={} error={}", tenant.actorId(),
                            ex.getClass().getSimpleName());
                    finish.run();
                }
            }

            @Override
            public void onStreamClosed() {
                finish.run();
            }
        };

        ReminderStreamPort.ReminderSubscription local = port.subscribe(tenant, lastEventId, listener);
        subscription[0] = local;
        if (finished.get()) {
            // 端口在订阅调用内部就触发了 onStreamClosed：此时 finish 已经跑过，补关订阅防悬挂
            local.close();
        }
        if (heartbeatScheduler != null && heartbeatMillis > 0) {
            heartbeat[0] = heartbeatScheduler.scheduleWithFixedDelay(() -> {
                if (finished.get()) {
                    return;
                }
                try {
                    String heartbeatId = PublicId.random().value();
                    send(emitter, "heartbeat", frame("heartbeat", heartbeatId, java.time.Instant.now()));
                } catch (IOException | RuntimeException ex) {
                    log.warn("remind sse 心跳失败 actor={} error={}", tenant.actorId(),
                            ex.getClass().getSimpleName());
                    finish.run();
                }
            }, heartbeatMillis, heartbeatMillis, TimeUnit.MILLISECONDS);
        }
        emitter.onCompletion(finish::run);
        emitter.onTimeout(finish::run);
        emitter.onError(ex -> finish.run());
        return emitter;
    }

    private Map<String, Object> frame(String type, String eventId, java.time.Instant occurredAt) {
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", type);
        frame.put("eventId", eventId);
        frame.put("occurredAt", occurredAt.toString());
        return frame;
    }

    private void send(SseEmitter emitter, String name, Map<String, Object> payload) throws IOException {
        emitter.send(SseEmitter.event()
                .id(String.valueOf(payload.get("eventId")))
                .name(name)
                .data(payload, MediaType.APPLICATION_JSON));
    }
}
