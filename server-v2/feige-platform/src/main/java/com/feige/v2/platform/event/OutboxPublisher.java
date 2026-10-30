package com.feige.v2.platform.event;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.DeadLetterRepository;
import com.feige.v2.platform.port.EventTransport;
import com.feige.v2.platform.port.OutboxRepository;

/**
 * Outbox 投递器：租约 + 批量 + 指数退避 + 死信。
 *
 * <p>刻意不做"发送成功后再写库"的乐观路径：先抢占租约（写库）再发送，
 * 崩溃在两者之间只会造成重复投递，由消费侧 Inbox 吸收；反过来会造成丢事件。
 */
public final class OutboxPublisher {

    private final OutboxRepository outbox;
    private final EventTransport transport;
    private final DeadLetterRepository deadLetters;
    private final TimeProvider time;
    private final Duration lease;
    private final RetryPolicy retryPolicy;
    private final EventBusMetrics metrics;
    private V2Metrics v2Metrics = V2Metrics.noop();

    public void setMetrics(V2Metrics metrics) {
        this.v2Metrics = Objects.requireNonNull(metrics, "metrics");
    }

    public OutboxPublisher(OutboxRepository outbox,
                           EventTransport transport,
                           DeadLetterRepository deadLetters,
                           TimeProvider time,
                           Duration lease,
                           RetryPolicy retryPolicy) {
        this(outbox, transport, deadLetters, time, lease, retryPolicy, EventBusMetrics.noop());
    }

    public OutboxPublisher(OutboxRepository outbox,
                           EventTransport transport,
                           DeadLetterRepository deadLetters,
                           TimeProvider time,
                           Duration lease,
                           RetryPolicy retryPolicy,
                           EventBusMetrics metrics) {
        this.outbox = Objects.requireNonNull(outbox, "outbox");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.deadLetters = Objects.requireNonNull(deadLetters, "deadLetters");
        this.time = Objects.requireNonNull(time, "time");
        this.lease = Objects.requireNonNull(lease, "lease");
        this.retryPolicy = Objects.requireNonNull(retryPolicy, "retryPolicy");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    public Outcome publishBatch(String workerId, int limit) {
        Instant now = time.now();
        List<OutboxEvent> claimed = outbox.claimDue(workerId, now, limit, lease);
        int published = 0;
        int retried = 0;
        int dead = 0;
        int lost = 0;
        for (OutboxEvent event : claimed) {
            // 抢占写库已把 version 前移，这里记录的是"本次持有"的期望版本
            long heldVersion = event.version();
            Instant attemptAt = time.now();
            try {
                transport.send(event.queueName(), event.envelope());
            } catch (EventTransport.TransportException ex) {
                if (ex.retryable()) {
                    event.markFailed(workerId, attemptAt, ex, retryPolicyFor(event));
                } else {
                    event.markRejected(workerId, attemptAt, ex);
                }
                if (event.state() == OutboxState.DEAD) {
                    deadLetters.append(toDeadLetter(event, attemptAt));
                    metrics.onDeadLetter("OUTBOX", event.envelope().eventType());
                    dead++;
                } else {
                    retried++;
                }
                v2Metrics.outboxAttempt(event.queueName(), event.attempts());
                if (!outbox.update(event, heldVersion)) {
                    lost++;
                }
                continue;
            }
            event.markPublished(workerId, time.now());
            v2Metrics.outboxAttempt(event.queueName(), event.attempts());
            if (!outbox.update(event, heldVersion)) {
                // 版本冲突意味着租约已被别人接管；本条结果丢弃，由接管方决定终态
                lost++;
                continue;
            }
            published++;
        }
        metrics.onOutboxBatch(claimed.size(), dead);
        return new Outcome(claimed.size(), published, retried, dead, lost);
    }

    private RetryPolicy retryPolicyFor(OutboxEvent event) {
        return switch (event.envelope().kind().category()) {
            case MONEY, TRADE -> RetryPolicy.MONEY;
            default -> retryPolicy;
        };
    }

    private DeadLetterEntry toDeadLetter(OutboxEvent event, Instant now) {
        return new DeadLetterEntry(event.id() + "#dlq", "OUTBOX", event.eventId(),
                event.envelope().eventType(), null, new byte[0],
                "RETRY_EXHAUSTED", event.lastError(), event.attempts(), now,
                event.envelope().kind().requiresDurableDelivery(), DeadLetterEntry.State.OPEN, 1L);
    }

    /** 供监控面板与告警阈值使用的批次结果。 */
    public record Outcome(int claimed, int published, int retried, int dead, int leaseLost) {

        public boolean healthy() {
            return dead == 0;
        }
    }
}
