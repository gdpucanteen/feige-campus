package com.feige.v2.platform.event;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.DeadLetterRepository;
import com.feige.v2.platform.port.InboxRepository;
import com.feige.v2.platform.port.EventTransport;

/**
 * 消费者模板：先写 Inbox 事实，再跑业务事务，成功后才 ACK。
 *
 * <p>三段崩溃窗口的收敛方式：
 * <ul>
 *   <li>写 Inbox 前崩溃 → 消息未 ACK，重投，走同一幂等路径；</li>
 *   <li>写 Inbox 后、业务前崩溃 → RECEIVED 未变，重投后重跑业务（业务侧以自身幂等键收敛）；</li>
 *   <li>业务完成、Inbox 未落 PROCESSED 就崩溃 → 重投重跑，业务幂等键保证只生效一次。</li>
 * </ul>
 * 也就是说"只生效一次"由 <em>业务幂等键 + Inbox 判重</em> 共同保证，模板本身不承诺。
 */
public final class InboxConsumerTemplate {

    /** 业务处理器：返回摘要字符串；抛异常表示失败，由模板决定重试或死信。 */
    public interface BusinessHandler {
        String handle(DomainEventEnvelope<?> envelope) throws Exception;
    }

    public enum Result {
        /** 首次执行成功 */
        PROCESSED,
        /** 命中 Inbox 已处理事实，未重复执行 */
        DUPLICATE,
        /** 业务失败但可重试 */
        RETRY,
        /** 业务失败且不可重试，已进死信 */
        DEAD
    }

    private final InboxRepository inbox;
    private final DeadLetterRepository deadLetters;
    private final TimeProvider time;
    private final int maxAttempts;
    private final EventBusMetrics metrics;

    /** @deprecated 仅供既有测试装配；生产装配必须传 metrics（V2PlatformConfiguration）。 */
    @Deprecated
    public InboxConsumerTemplate(InboxRepository inbox, DeadLetterRepository deadLetters, TimeProvider time, int maxAttempts) {
        this(inbox, deadLetters, time, maxAttempts, EventBusMetrics.noop());
    }

    public InboxConsumerTemplate(InboxRepository inbox, DeadLetterRepository deadLetters, TimeProvider time,
                                 int maxAttempts, EventBusMetrics metrics) {
        this.inbox = Objects.requireNonNull(inbox, "inbox");
        this.deadLetters = Objects.requireNonNull(deadLetters, "deadLetters");
        this.time = Objects.requireNonNull(time, "time");
        this.maxAttempts = maxAttempts < 1 ? 5 : maxAttempts;
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    public Result consume(String consumerGroup, DomainEventEnvelope<?> envelope, String payloadHash, BusinessHandler handler) {
        Objects.requireNonNull(envelope, "envelope");
        Instant now = time.now();
        Optional<InboxEvent> existing = inbox.find(envelope.eventId(), consumerGroup);
        InboxEvent event;
        int attemptsAtLoad;
        if (existing.isPresent()) {
            event = existing.get();
            try {
                event.assertSamePayload(payloadHash);
            } catch (V2Exception conflict) {
                // 同 eventId 不同 payload_hash：重放被篡改，P0 信号先于死信流程记录
                metrics.onInboxPayloadConflict(consumerGroup);
                throw conflict;
            }
            if (event.alreadyProcessed()) {
                metrics.onInboxDuplicate(consumerGroup);
                return Result.DUPLICATE;
            }
            if (event.state() == InboxEvent.State.FAILED) {
                if (event.attempts() >= maxAttempts) {
                    deadLetters.append(deadLetter(envelope, consumerGroup, payloadHash, event, now,
                            "RETRY_EXHAUSTED"));
                    metrics.onDeadLetter("INBOX", envelope.eventType());
                    return Result.DEAD;
                }
                event.retry();
            }
            attemptsAtLoad = event.attempts();
        } else {
            attemptsAtLoad = 0;
            event = InboxEvent.received(envelope.eventId(), consumerGroup, envelope.eventType(), payloadHash,
                    envelope.aggregateType(), envelope.aggregateId());
            if (!inbox.insertIfAbsent(event)) {
                // 并发投递：另一个消费者已登记，本条按重复处理
                metrics.onInboxDuplicate(consumerGroup);
                return Result.DUPLICATE;
            }
        }

        try {
            String summary = handler.handle(envelope);
            event.markProcessed(summary, time.now());
            inbox.update(event, attemptsAtLoad);
            return Result.PROCESSED;
        } catch (Exception ex) {
            event.markFailed(ex);
            // CAS 锚 = 本轮开始前行上的 attempts：失败计数必须真正持久化，
            // 否则 attempts 永远停在 0，RETRY 无限循环、死信台账永远缺失（DeadLetterReplayIT 实证）。
            inbox.update(event, attemptsAtLoad);
            if (!retryable(ex)) {
                deadLetters.append(deadLetter(envelope, consumerGroup, payloadHash, event, time.now(),
                        ex.getClass().getSimpleName()));
                metrics.onDeadLetter("INBOX", envelope.eventType());
                return Result.DEAD;
            }
            return Result.RETRY;
        }
    }

    /**
     * 解码/路由阶段的确定性失败（负载解封失败、登记表漂移）：处理器从未到达，但事件身份已可用。
     * 直接建立 Inbox 失败事实并落死信台账，返回 {@link Result#DEAD} 让调用方按 DEAD 协议确认
     * （nack requeue=false，原件进 DLX 供授权重放）——绝不留在 broker 无限重投
     * （D-B26-001：毒报文会占死 prefetch 槽位；与 {@code RabbitEventConsumer} 注明的
     * "解密失败走 Inbox→死信表"口径一致）。
     *
     * <p>负载无法解封时 {@code payloadHash} 传 {@code null}：事实与台账如实记 {@code unavailable}，
     * 不伪造一个看似可自证的哈希。
     *
     * @param eventVersion 用于 durable 判定；解析不出（不应发生：类型头在解封前已校验）按 durable 处理
     * @return 恒为 {@link Result#DEAD}
     */
    public Result deadLetterUnprocessed(String consumerGroup, String eventId, String eventType, int eventVersion,
                                        String payloadHash, String reason) {
        Objects.requireNonNull(eventId, "eventId");
        Instant now = time.now();
        String recordedHash = payloadHash == null ? "unavailable" : payloadHash;
        InboxEvent event = InboxEvent.received(eventId, consumerGroup, eventType, recordedHash,
                "UNKNOWN", "UNKNOWN");
        if (!inbox.insertIfAbsent(event)) {
            // 同一物理报文在 ack 前的极小窗口内重投：按重复处理，不重复落台账。
            metrics.onInboxDuplicate(consumerGroup);
            return Result.DUPLICATE;
        }
        event.markFailed(new IllegalStateException(reason));
        inbox.update(event, 0);
        deadLetters.append(new DeadLetterEntry(eventId + "@" + consumerGroup, "INBOX", eventId, eventType,
                consumerGroup, recordedHash.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "DECODE_PIPELINE", "consumer=" + consumerGroup + " " + reason,
                maxAttempts, now, durableDelivery(eventType, eventVersion), DeadLetterEntry.State.OPEN, 1L));
        metrics.onDeadLetter("INBOX", eventType);
        return Result.DEAD;
    }

    private boolean durableDelivery(String eventType, int eventVersion) {
        try {
            return EventKind.resolve(eventType, eventVersion).requiresDurableDelivery();
        } catch (RuntimeException unknown) {
            // 登记表与拓扑漂移时按 durable 处理：宁可要求人工授权重放，不可放任静默丢失。
            return true;
        }
    }

    private boolean retryable(Throwable error) {
        if (error instanceof V2Exception v2) {
            return v2.errorCode().retryable();
        }
        if (error instanceof EventTransport.TransportException transport) {
            return transport.retryable();
        }
        return !(error instanceof IllegalArgumentException || error instanceof UnsupportedOperationException);
    }

    private DeadLetterEntry deadLetter(DomainEventEnvelope<?> envelope, String consumerGroup, String payloadHash,
                                       InboxEvent event, Instant now, String errorClass) {
        return new DeadLetterEntry(envelope.eventId() + "@" + consumerGroup, "INBOX", envelope.eventId(),
                envelope.eventType(), consumerGroup, payloadHash.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                errorClass, "consumer=" + consumerGroup, event.attempts(), now,
                envelope.kind().requiresDurableDelivery(), DeadLetterEntry.State.OPEN, 1L);
    }
}
