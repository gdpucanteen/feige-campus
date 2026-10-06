package com.feige.v2.bootstrap.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.event.DeadLetterEntry;
import com.feige.v2.platform.event.OutboxEvent;
import com.feige.v2.platform.event.OutboxPublisher;
import com.feige.v2.platform.event.OutboxState;
import com.feige.v2.platform.event.RetryPolicy;
import com.feige.v2.platform.port.DeadLetterRepository;
import com.feige.v2.platform.port.EventTransport;
import com.feige.v2.platform.port.OutboxRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Outbox 分发循环的编排语义：成功标记、失败退避不丢事件、空批次直返、
 * 调度循环吞掉批次级异常（下一轮照常），真库 CAS/租约由 OutboxRepositoryJooq 与平台单测负责。
 */
class OutboxDispatcherTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    /** 事件 ID 必须是规范 UUID：信封构造期已拒绝 "evt-1" 这类测试串，所以这里给一个稳定的合法值。*/
    private static final String EVT_1 = "01991306-7c39-7000-8000-0000000000e1";

    private FakeOutbox outbox;
    private FakeDeadLetters deadLetters;
    private FakeTransport transport;
    private TimeProvider.MutableTimeProvider time;
    private OutboxDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        outbox = new FakeOutbox();
        deadLetters = new FakeDeadLetters();
        transport = new FakeTransport();
        time = TimeProvider.mutable(T0);
        OutboxPublisher publisher = new OutboxPublisher(outbox, transport, deadLetters, time,
                Duration.ofSeconds(30), new RetryPolicy(Duration.ofSeconds(2), Duration.ofMinutes(15), 3));
        dispatcher = new OutboxDispatcher(publisher, "worker-test", 100);
    }

    @Test
    @DisplayName("成功批次：事件经传输发出并标记 PUBLISHED")
    void publishesAndMarksPublished() {
        outbox.append(pendingEvent(EVT_1));

        OutboxPublisher.Outcome outcome = dispatcher.dispatchDue();

        assertThat(outcome.claimed()).isEqualTo(1);
        assertThat(outcome.published()).isEqualTo(1);
        assertThat(transport.sent).containsExactly(EVT_1);
        assertThat(outbox.rows.get(EVT_1).state()).isEqualTo(OutboxState.PUBLISHED);
        assertThat(deadLetters.rows).isEmpty();
    }

    @Test
    @DisplayName("可重试失败：按退避记账回到 FAILED，事件不丢；退避到期后下一轮发出")
    void retryableFailureKeepsEventAndRetriesLater() {
        outbox.append(pendingEvent(EVT_1));
        transport.failuresRemaining = 1;

        OutboxPublisher.Outcome first = dispatcher.dispatchDue();

        assertThat(first.published()).isZero();
        assertThat(first.retried()).isEqualTo(1);
        OutboxEvent failed = outbox.rows.get(EVT_1);
        assertThat(failed.state()).isEqualTo(OutboxState.FAILED);
        assertThat(failed.nextRetryAt()).as("退避 2s 起，事件留在库里等下一轮").isAfter(T0);
        assertThat(deadLetters.rows).as("远未到死信条件").isEmpty();

        time.advance(Duration.ofSeconds(30));
        OutboxPublisher.Outcome second = dispatcher.dispatchDue();

        assertThat(second.published()).isEqualTo(1);
        assertThat(transport.sent).containsExactly(EVT_1);
        assertThat(outbox.rows.get(EVT_1).state()).isEqualTo(OutboxState.PUBLISHED);
    }

    @Test
    @DisplayName("不可重试失败：立即进死信留档，不退避空转")
    void nonRetryableFailureGoesToDeadLetter() {
        outbox.append(pendingEvent(EVT_1));
        transport.failuresRemaining = 1;
        transport.retryable = false;

        OutboxPublisher.Outcome outcome = dispatcher.dispatchDue();

        assertThat(outcome.dead()).isEqualTo(1);
        assertThat(outbox.rows.get(EVT_1).state()).isEqualTo(OutboxState.DEAD);
        assertThat(deadLetters.rows).hasSize(1);
        assertThat(deadLetters.rows.get(0).eventId()).isEqualTo(EVT_1);
    }

    @Test
    @DisplayName("空批次直接返回：不触传输，结果归零")
    void emptyBatchReturnsImmediately() {
        OutboxPublisher.Outcome outcome = dispatcher.dispatchDue();

        assertThat(outcome.claimed()).isZero();
        assertThat(transport.sent).isEmpty();
        assertThat(deadLetters.rows).isEmpty();
    }

    @Test
    @DisplayName("批次级异常（存储抖动）被循环吞掉：返回空结果，调度不停摆")
    void batchExceptionIsContained() {
        outbox.append(pendingEvent(EVT_1));
        transport.crash = new IllegalStateException("connection reset");

        OutboxPublisher.Outcome outcome = dispatcher.dispatchDue();

        assertThat(outcome.claimed()).isZero();
        assertThat(deadLetters.rows).isEmpty();
        // 事件仍处于被租约持有的 PUBLISHING：租约到期后按"可能已发出"接手，消费侧 Inbox 吸收重复
        assertThat(outbox.rows.get(EVT_1).state()).isEqualTo(OutboxState.PUBLISHING);

        transport.crash = null;
        time.advance(Duration.ofSeconds(31));
        assertThat(dispatcher.dispatchDue().published()).as("租约过期后可重新接手").isEqualTo(1);
    }

    @Test
    @DisplayName("workerId 与 batch-size 在构造期校验：空署名会让多副本租约互斥失效")
    void rejectsBlankWorkerIdAndNonPositiveBatch() {
        OutboxPublisher publisher = new OutboxPublisher(outbox, transport, deadLetters,
                TimeProvider.fixed(T0), Duration.ofSeconds(30), RetryPolicy.DEFAULT);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new OutboxDispatcher(publisher, " ", 10))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("workerId");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new OutboxDispatcher(publisher, "w", 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("batch-size");
    }

    // ------------------------------------------------------------------ fakes

    private static OutboxEvent pendingEvent(String eventId) {
        DomainEventEnvelope<String> envelope = DomainEventEnvelope.of(EventKind.NOTIFICATION_ISSUED,
                eventId, "agg-1", 7L, T0, null, "payload");
        return OutboxEvent.pending(envelope, "hash-" + eventId, T0);
    }

    /** 与 platform 测试的 InMemoryOutbox 同一套租约/版本语义，本模块自持一份。 */
    private static final class FakeOutbox implements OutboxRepository {

        private final Map<String, OutboxEvent> rows = new LinkedHashMap<>();
        private final Map<String, Long> versions = new LinkedHashMap<>();

        public void append(OutboxEvent event) {
            rows.put(event.eventId(), event);
            versions.put(event.id(), event.version());
        }

        @Override
        public List<OutboxEvent> claimDue(String workerId, Instant now, int limit, Duration lease) {
            List<OutboxEvent> due = rows.values().stream()
                    .filter(event -> event.due(now))
                    .sorted(Comparator.comparing(OutboxEvent::nextRetryAt))
                    .limit(limit)
                    .toList();
            for (OutboxEvent event : due) {
                event.claim(workerId, now, lease);
                versions.put(event.id(), event.version());
            }
            return new ArrayList<>(due);
        }

        @Override
        public boolean update(OutboxEvent event, long expectedVersion) {
            Long current = versions.get(event.id());
            if (current == null || current != expectedVersion) {
                return false;
            }
            versions.put(event.id(), event.version());
            return true;
        }

        @Override
        public Optional<OutboxEvent> findByEventId(String eventId) {
            return Optional.ofNullable(rows.get(eventId));
        }

        @Override
        public List<OutboxEvent> findForReplay(String aggregateType, String aggregateId,
                                               Instant from, Instant to, int limit) {
            return List.of();
        }

        @Override
        public long countByState(OutboxState state, Instant now) {
            return rows.values().stream().filter(event -> event.state() == state).count();
        }

        @Override
        public int purgePublished(Instant olderThan, int limit) {
            List<String> toRemove = rows.values().stream()
                    .filter(event -> event.state() == OutboxState.PUBLISHED)
                    .filter(event -> event.publishedAt() != null && event.publishedAt().isBefore(olderThan))
                    .map(OutboxEvent::eventId)
                    .limit(limit)
                    .toList();
            toRemove.forEach(rows::remove);
            versions.keySet().removeAll(toRemove);
            return toRemove.size();
        }
    }

    private static final class FakeDeadLetters implements DeadLetterRepository {

        private final List<DeadLetterEntry> rows = new ArrayList<>();

        @Override
        public void append(DeadLetterEntry entry) {
            rows.add(entry);
        }

        @Override
        public Optional<DeadLetterEntry> find(String id) {
            return Optional.empty();
        }

        @Override
        public List<DeadLetterEntry> findOpen(int limit) {
            return List.of();
        }

        @Override
        public boolean update(DeadLetterEntry entry, long expectedVersion) {
            return true;
        }
    }

    private static final class FakeTransport implements EventTransport {

        private final List<String> sent = new ArrayList<>();
        private volatile int failuresRemaining;
        private volatile boolean retryable = true;
        private volatile RuntimeException crash;

        @Override
        public void send(String queueName, DomainEventEnvelope<?> envelope) throws TransportException {
            RuntimeException crash = this.crash;
            if (crash != null) {
                throw crash;
            }
            if (failuresRemaining > 0) {
                failuresRemaining--;
                throw new TransportException("渠道抖动", retryable);
            }
            sent.add(envelope.eventId());
        }
    }
}
