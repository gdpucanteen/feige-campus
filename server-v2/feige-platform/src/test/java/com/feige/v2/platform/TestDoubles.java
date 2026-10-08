package com.feige.v2.platform;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.kernel.error.V2Exception;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.platform.event.CallbackInboxRecord;
import com.feige.v2.platform.event.DeadLetterEntry;
import com.feige.v2.platform.event.InboxEvent;
import com.feige.v2.platform.event.OutboxEvent;
import com.feige.v2.platform.event.OutboxState;
import com.feige.v2.platform.jobs.DurableJob;
import com.feige.v2.platform.port.CallbackInboxRepository;
import com.feige.v2.platform.port.DeadLetterRepository;
import com.feige.v2.platform.port.DurableJobRepository;
import com.feige.v2.platform.port.EventTransport;
import com.feige.v2.platform.port.InboxRepository;
import com.feige.v2.platform.port.OutboxRepository;

/**
 * 事件平台的内存替身：只在测试里出现，用来在"进程崩溃"的每一段插入断点。
 *
 * <p>{@code crashAt} 模拟的是进程死亡 —— 抛出后不执行任何补偿，状态停留在崩溃那一刻，
 * 这正是主执行文档要求的验证方式（不得用 mock 直接返回成功）。
 */
public final class TestDoubles {

    private TestDoubles() {
    }

    public static final class CrashSignal extends RuntimeException {
        public CrashSignal(String where) {
            super("模拟进程崩溃: " + where);
        }
    }

    public static final class InMemoryOutbox implements OutboxRepository {

        private final Map<String, OutboxEvent> rows = new LinkedHashMap<>();
        private final Map<String, Long> versions = new LinkedHashMap<>();

        public synchronized void put(OutboxEvent event) {
            rows.put(event.eventId(), event);
            versions.put(event.id(), event.version());
        }

        @Override
        public synchronized void append(OutboxEvent event) {
            put(event);
        }

        @Override
        public synchronized List<OutboxEvent> claimDue(String workerId, Instant now, int limit, Duration lease) {
            List<OutboxEvent> due = rows.values().stream()
                    .filter(event -> event.due(now))
                    .sorted(Comparator.comparing(OutboxEvent::nextRetryAt))
                    .limit(limit)
                    .toList();
            List<OutboxEvent> claimed = new ArrayList<>();
            for (OutboxEvent event : due) {
                event.claim(workerId, now, lease);
                versions.put(event.id(), event.version());
                claimed.add(event);
            }
            return claimed;
        }

        @Override
        public synchronized boolean update(OutboxEvent event, long expectedVersion) {
            Long current = versions.get(event.id());
            if (current == null || current != expectedVersion) {
                return false;
            }
            versions.put(event.id(), event.version());
            rows.put(event.eventId(), event);
            return true;
        }

        @Override
        public synchronized Optional<OutboxEvent> findByEventId(String eventId) {
            return Optional.ofNullable(rows.get(eventId));
        }

        @Override
        public synchronized List<OutboxEvent> findForReplay(String aggregateType, String aggregateId,
                                                            Instant from, Instant to, int limit) {
            return rows.values().stream()
                    .filter(event -> aggregateType == null || aggregateType.equals(event.envelope().aggregateType()))
                    .filter(event -> aggregateId == null || aggregateId.equals(event.envelope().aggregateId()))
                    .filter(event -> !event.envelope().occurredAt().isBefore(from)
                            && !event.envelope().occurredAt().isAfter(to))
                    .limit(limit)
                    .toList();
        }

        @Override
        public synchronized long countByState(OutboxState state, Instant now) {
            return rows.values().stream().filter(event -> event.state() == state).count();
        }

        @Override
        public synchronized int purgePublished(Instant olderThan, int limit) {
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

        public synchronized List<OutboxEvent> all() {
            return List.copyOf(rows.values());
        }
    }

    public static final class RecordingTransport implements EventTransport {

        private final List<String> sent = new ArrayList<>();
        private final AtomicInteger failuresRemaining = new AtomicInteger();
        private volatile String crashAt = null;
        private volatile boolean retryableFailure = true;

        @Override
        public void send(String queueName, DomainEventEnvelope<?> envelope) throws TransportException {
            if (crashAt != null && crashAt.equals("SEND")) {
                throw new CrashSignal(crashAt);
            }
            if (failuresRemaining.getAndUpdate(value -> value > 0 ? value - 1 : 0) > 0) {
                throw new TransportException("渠道抖动", retryableFailure);
            }
            synchronized (sent) {
                sent.add(envelope.eventId());
            }
        }

        public List<String> sent() {
            synchronized (sent) {
                return List.copyOf(sent);
            }
        }

        public RecordingTransport failNext(int times, boolean retryable) {
            this.retryableFailure = retryable;
            failuresRemaining.set(times);
            return this;
        }

        public RecordingTransport crashAtSend() {
            this.crashAt = "SEND";
            return this;
        }

        public RecordingTransport heal() {
            this.crashAt = null;
            return this;
        }
    }

    public static final class InMemoryInbox implements InboxRepository {

        private final Map<String, InboxEvent> rows = new ConcurrentHashMap<>();
        private volatile String crashAt = null;

        private static String key(String eventId, String group) {
            return eventId + "@" + group;
        }

        @Override
        public Optional<InboxEvent> find(String eventId, String group) {
            if (crashAt != null && crashAt.equals("FIND")) {
                throw new CrashSignal(crashAt);
            }
            return Optional.ofNullable(rows.get(key(eventId, group)));
        }

        @Override
        public boolean insertIfAbsent(InboxEvent event) {
            return rows.putIfAbsent(key(event.eventId(), event.consumerGroup()), event) == null;
        }

        @Override
        public boolean update(InboxEvent event, int expectedAttempts) {
            if (crashAt != null && crashAt.equals("UPDATE")) {
                throw new CrashSignal(crashAt);
            }
            rows.put(key(event.eventId(), event.consumerGroup()), event);
            return true;
        }

        public void crashAt(String point) {
            this.crashAt = point;
        }

        public void heal() {
            this.crashAt = null;
        }

        public InboxEvent get(String eventId, String group) {
            return rows.get(key(eventId, group));
        }

        /** V24 对齐端口新方法：FAILED 行重置回 RECEIVED、attempts 归零；PROCESSED/不存在返回 false。 */
        @Override
        public boolean resetForReplay(String eventId, String consumerGroup) {
            InboxEvent row = rows.get(key(eventId, consumerGroup));
            if (row == null || row.state() == InboxEvent.State.PROCESSED) {
                return false;
            }
            try {
                row.retry();
                return true;
            } catch (V2Exception ex) {
                return false;
            }
        }

        public int size() {
            return rows.size();
        }
    }

    public static final class InMemoryDeadLetter implements DeadLetterRepository {

        private final Map<String, DeadLetterEntry> rows = new LinkedHashMap<>();

        @Override
        public synchronized void append(DeadLetterEntry entry) {
            rows.put(entry.id(), entry);
        }

        @Override
        public synchronized Optional<DeadLetterEntry> find(String id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public synchronized List<DeadLetterEntry> findOpen(int limit) {
            return rows.values().stream().filter(entry -> entry.state() == DeadLetterEntry.State.OPEN).limit(limit).toList();
        }

        @Override
        public synchronized boolean update(DeadLetterEntry entry, long expectedVersion) {
            rows.put(entry.id(), entry);
            return true;
        }

        public synchronized int size() {
            return rows.size();
        }

        public synchronized List<DeadLetterEntry> all() {
            return List.copyOf(rows.values());
        }
    }

    public static final class InMemoryJobs implements DurableJobRepository {

        private final Map<String, DurableJob> rows = new LinkedHashMap<>();
        private final Map<String, Long> versions = new LinkedHashMap<>();

        @Override
        public synchronized boolean appendIfAbsent(DurableJob job) {
            String key = job.jobType() + "#" + job.businessKey();
            if (rows.containsKey(key)) {
                return false;
            }
            rows.put(key, job);
            versions.put(job.id(), job.version());
            return true;
        }

        @Override
        public synchronized List<DurableJob> claimDue(String jobType, String workerId, Instant now, int limit, Duration lease) {
            List<DurableJob> due = rows.values().stream()
                    .filter(job -> job.jobType().equals(jobType))
                    .filter(job -> job.due(now))
                    .limit(limit)
                    .toList();
            for (DurableJob job : due) {
                job.claim(workerId, now, lease);
                versions.put(job.id(), job.version());
            }
            return due;
        }

        @Override
        public synchronized boolean update(DurableJob job, long expectedVersion) {
            Long current = versions.get(job.id());
            if (current == null || current != expectedVersion) {
                return false;
            }
            versions.put(job.id(), job.version());
            rows.put(job.jobType() + "#" + job.businessKey(), job);
            return true;
        }

        @Override
        public synchronized Optional<DurableJob> findByBusinessKey(String jobType, String businessKey) {
            return Optional.ofNullable(rows.get(jobType + "#" + businessKey));
        }

        @Override
        public synchronized long countStalled(Instant now) {
            return rows.values().stream().filter(job -> job.state() == DurableJob.State.FAILED).count();
        }
    }

    public static final class InMemoryCallbackInbox implements CallbackInboxRepository {

        private final Map<String, CallbackInboxRecord> rows = new LinkedHashMap<>();

        @Override
        public synchronized boolean appendIfAbsent(CallbackInboxRecord record) {
            String key = record.channel() + "#" + record.notificationId();
            if (rows.containsKey(key)) {
                return false;
            }
            rows.put(key, record);
            return true;
        }

        @Override
        public synchronized Optional<CallbackInboxRecord> find(String channel, String notificationId) {
            return Optional.ofNullable(rows.get(channel + "#" + notificationId));
        }

        @Override
        public synchronized Optional<CallbackInboxRecord> findById(String id) {
            return rows.values().stream().filter(record -> record.id().equals(id)).findFirst();
        }

        @Override
        public synchronized boolean update(CallbackInboxRecord record, long expectedVersion) {
            rows.put(record.channel() + "#" + record.notificationId(), record);
            return true;
        }

        @Override
        public synchronized long countUnprocessed(Instant now) {
            return rows.values().stream()
                    .filter(record -> record.processState() == CallbackInboxRecord.ProcessState.RECEIVED)
                    .count();
        }
    }


}
