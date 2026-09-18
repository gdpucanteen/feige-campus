package com.feige.v2.platform.event;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.event.DomainEventEnvelope;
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

    public InboxConsumerTemplate(InboxRepository inbox, DeadLetterRepository deadLetters, TimeProvider time, int maxAttempts) {
        this.inbox = Objects.requireNonNull(inbox, "inbox");
        this.deadLetters = Objects.requireNonNull(deadLetters, "deadLetters");
        this.time = Objects.requireNonNull(time, "time");
        this.maxAttempts = maxAttempts < 1 ? 5 : maxAttempts;
    }

    public Result consume(String consumerGroup, DomainEventEnvelope<?> envelope, String payloadHash, BusinessHandler handler) {
        Objects.requireNonNull(envelope, "envelope");
        Instant now = time.now();
        Optional<InboxEvent> existing = inbox.find(envelope.eventId(), consumerGroup);
        InboxEvent event;
        if (existing.isPresent()) {
            event = existing.get();
            event.assertSamePayload(payloadHash);
            if (event.alreadyProcessed()) {
                return Result.DUPLICATE;
            }
            if (event.state() == InboxEvent.State.FAILED) {
                if (event.attempts() >= maxAttempts) {
                    deadLetters.append(deadLetter(envelope, consumerGroup, payloadHash, event, now,
                            "RETRY_EXHAUSTED"));
                    return Result.DEAD;
                }
                event.retry();
            }
        } else {
            event = InboxEvent.received(envelope.eventId(), consumerGroup, payloadHash,
                    envelope.aggregateType(), envelope.aggregateId());
            if (!inbox.insertIfAbsent(event)) {
                // 并发投递：另一个消费者已登记，本条按重复处理
                return Result.DUPLICATE;
            }
        }

        try {
            String summary = handler.handle(envelope);
            event.markProcessed(summary, time.now());
            inbox.update(event, now);
            return Result.PROCESSED;
        } catch (Exception ex) {
            event.markFailed(ex);
            inbox.update(event, now);
            if (!retryable(ex)) {
                deadLetters.append(deadLetter(envelope, consumerGroup, payloadHash, event, time.now(),
                        ex.getClass().getSimpleName()));
                return Result.DEAD;
            }
            return Result.RETRY;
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
