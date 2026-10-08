package com.feige.v2.infrastructure.db;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.infrastructure.event.JacksonEventCodec;
import com.feige.v2.platform.event.OutboxEvent;
import com.feige.v2.platform.event.OutboxState;
import com.feige.v2.platform.port.OutboxRepository;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code outbox_event} 的 jOOQ 仓储。
 *
 * <p>三条实现约束：
 * 1) 抢占用 {@code FOR UPDATE SKIP LOCKED}，多副本 worker 不会互相阻塞也不会双抢；
 * 2) 所有写回都是 {@code WHERE id = ? AND version = ?} 的 CAS，返回 false 时调用方必须放弃；
 * 3) 时间列一律 UTC {@code DATETIME(6)}，与 {@code TimeProvider} 对齐，禁止依赖会话时区。
 */
public final class OutboxRepositoryJooq implements OutboxRepository {

    private static final Table<?> OUTBOX = table(name("outbox_event"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<String> EVENT_ID = field(name("event_id"), String.class);
    private static final Field<String> EVENT_TYPE = field(name("event_type"), String.class);
    private static final Field<Integer> EVENT_VERSION = field(name("event_version"), Integer.class);
    private static final Field<String> AGGREGATE_TYPE = field(name("aggregate_type"), String.class);
    private static final Field<String> AGGREGATE_ID = field(name("aggregate_id"), String.class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<String> TRACE_ID = field(name("trace_id"), String.class);
    private static final Field<String> PRODUCER = field(name("producer"), String.class);
    private static final Field<String> QUEUE_NAME = field(name("queue_name"), String.class);
    private static final Field<String> PRIORITY = field(name("priority"), String.class);
    private static final Field<byte[]> PAYLOAD = field(name("payload_ciphertext"), byte[].class);
    private static final Field<String> PAYLOAD_HASH = field(name("payload_hash"), String.class);
    private static final Field<String> STATUS = field(name("status"), String.class);
    private static final Field<Integer> ATTEMPTS = field(name("attempts"), Integer.class);
    private static final Field<Object> NEXT_RETRY_AT = field(name("next_retry_at"), Object.class);
    private static final Field<String> LEASE_OWNER = field(name("lease_owner"), String.class);
    private static final Field<Object> LEASE_UNTIL = field(name("lease_until"), Object.class);
    private static final Field<String> LAST_ERROR = field(name("last_error"), String.class);
    private static final Field<Object> CREATED_AT = field(name("created_at"), Object.class);
    private static final Field<Object> PUBLISHED_AT = field(name("published_at"), Object.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    // MySQL FIELD() 保证 CRITICAL>HIGH>NORMAL>LOW，字典序会把 NORMAL 排到 LOW 后面
    private static final Field<Integer> PRIORITY_ORDER = field("FIELD(priority, 'CRITICAL', 'HIGH', 'NORMAL', 'LOW')", Integer.class);

    private final org.jooq.DSLContext dsl;
    private final JacksonEventCodec codec;
    private final int maxAttempts;

    public OutboxRepositoryJooq(org.jooq.DSLContext dsl, JacksonEventCodec codec, int maxAttempts) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.maxAttempts = maxAttempts < 1 ? 8 : maxAttempts;
    }

    @Override
    public void append(OutboxEvent event) {
        var envelope = event.envelope();
        try {
            dsl.insertInto(OUTBOX)
                    .set(ID, UuidBytes.toBytes(envelope.eventId()))
                    .set(EVENT_ID, envelope.eventId())
                    .set(EVENT_TYPE, envelope.eventType())
                    .set(EVENT_VERSION, envelope.eventVersion())
                    .set(AGGREGATE_TYPE, envelope.aggregateType())
                    .set(AGGREGATE_ID, envelope.aggregateId())
                    .set(TENANT_ID, envelope.tenantId())
                    .set(TRACE_ID, envelope.traceId())
                    .set(PRODUCER, envelope.producer())
                    .set(QUEUE_NAME, event.queueName())
                    .set(PRIORITY, envelope.kind().priority().name())
                    .set(PAYLOAD, codec.encryptPayload(envelope.payload(), envelope.eventId()))
                    .set(PAYLOAD_HASH, event.payloadHash())
                    .set(STATUS, OutboxState.PENDING.name())
                    .set(ATTEMPTS, 0)
                    .set(NEXT_RETRY_AT, utc(event.nextRetryAt()))
                    .set(CREATED_AT, utc(envelope.occurredAt()))
                    .set(VERSION, event.version())
                    .execute();
        } catch (RuntimeException ex) {
            // 只有"同一 eventId 再发一次"可以什么都不做——至少一次投递必然出现重复发布。
            // 原先这里用 onConflictDoNothing()（MySQL 渲染成 INSERT IGNORE）且不看返回行数：
            // 列宽溢出、非空违规、截断都会被降级成 warning，事件根本没落表而调用方以为发布成功了，
            // 业务事务照常提交。Outbox 的契约是"落不下就让业务失败"，所以其余错误一律照抛。
            if (!DuplicateKeys.isDuplicateKey(ex)) {
                throw ex;
            }
        }
    }

    @Override
    public List<OutboxEvent> claimDue(String workerId, Instant now, int limit, Duration lease) {
        var rows = dsl.selectFrom(OUTBOX)
                .where(STATUS.in(OutboxState.PENDING.name(), OutboxState.FAILED.name())
                        .and(NEXT_RETRY_AT.le(utc(now)))
                        .and(LEASE_UNTIL.isNull().or(LEASE_UNTIL.le(utc(now)))))
                .or(STATUS.eq(OutboxState.PUBLISHING.name()).and(LEASE_UNTIL.le(utc(now))))
                .orderBy(PRIORITY_ORDER, NEXT_RETRY_AT.asc())
                .limit(limit)
                .forUpdate()
                .skipLocked()
                .fetch();
        List<OutboxEvent> claimed = new ArrayList<>(rows.size());
        for (Record row : rows) {
            OutboxEvent event = map(row);
            event.claim(workerId, now, lease);
            if (!update(event, event.version() - 1)) {
                continue;
            }
            claimed.add(event);
        }
        return claimed;
    }

    @Override
    public boolean update(OutboxEvent event, long expectedVersion) {
        return dsl.update(OUTBOX)
                .set(STATUS, event.state().name())
                .set(ATTEMPTS, event.attempts())
                .set(NEXT_RETRY_AT, utc(event.nextRetryAt()))
                .set(LEASE_OWNER, event.leaseOwner())
                .set(LEASE_UNTIL, event.leaseUntil() == null ? null : utc(event.leaseUntil()))
                .set(LAST_ERROR, event.lastError())
                .set(PUBLISHED_AT, event.publishedAt() == null ? null : utc(event.publishedAt()))
                .set(VERSION, expectedVersion + 1)
                .where(EVENT_ID.eq(event.eventId()))
                .and(VERSION.eq(expectedVersion))
                .execute() == 1;
    }

    @Override
    public Optional<OutboxEvent> findByEventId(String eventId) {
        return dsl.selectFrom(OUTBOX).where(EVENT_ID.eq(eventId)).fetch().stream().map(this::map).findFirst();
    }

    @Override
    public List<OutboxEvent> findForReplay(String aggregateType, String aggregateId, Instant from, Instant to, int limit) {
        var query = dsl.selectFrom(OUTBOX).where(CREATED_AT.greaterOrEqual(utc(from))).and(CREATED_AT.lessOrEqual(utc(to)));
        if (aggregateType != null && !aggregateType.isBlank()) {
            query = query.and(AGGREGATE_TYPE.eq(aggregateType));
        }
        if (aggregateId != null && !aggregateId.isBlank()) {
            query = query.and(AGGREGATE_ID.eq(aggregateId));
        }
        return query.orderBy(CREATED_AT.asc()).limit(limit).fetch(this::map);
    }

    @Override
    public long countByState(OutboxState state, Instant now) {
        // fetchOne(...) 的返回类型是 @Nullable：COUNT(*) 正常必有一行，但动态表没有列元数据兜底，
        // 让 null 自动拆箱就等于在监控/积压判定里塞一个 NPE→500。取不到就当 0。
        Long counted = dsl.selectCount().from(OUTBOX).where(STATUS.eq(state.name())).fetchOne(0, Long.class);
        return counted == null ? 0L : counted;
    }

    @Override
    public int purgePublished(Instant olderThan, int limit) {
        // 只删 PUBLISHED 终态且 published_at 已落（状态机保证两者同现，双谓词防历史脏行）；
        // DEAD/FAILED 是死信重放与审计的事实行，绝不在此清理。LIMIT 由调用方分批循环。
        return dsl.deleteFrom(OUTBOX)
                .where(STATUS.eq(OutboxState.PUBLISHED.name()))
                .and(PUBLISHED_AT.isNotNull())
                .and(PUBLISHED_AT.le(utc(olderThan)))
                .limit(limit)
                .execute();
    }

    private OutboxEvent map(Record row) {
        String eventId = row.get(EVENT_ID);
        EventKind kind = EventKind.resolve(row.get(EVENT_TYPE), row.get(EVENT_VERSION, int.class));
        JacksonEventCodec.OpenedPayload opened = codec.openPayload(row.get(PAYLOAD), eventId, java.util.Map.class);
        DomainEventEnvelope<Object> envelope = new DomainEventEnvelope<>(eventId, kind.eventType(),
                kind.eventVersion(), row.get(AGGREGATE_TYPE), row.get(AGGREGATE_ID),
                row.get(TENANT_ID),
                instant(row.get(CREATED_AT)), row.get(TRACE_ID), row.get(PRODUCER),
                opened.value(), java.util.Map.of());
        OutboxEvent event = new OutboxEvent(eventId, envelope, row.get(PAYLOAD_HASH), maxAttempts,
                instant(row.get(NEXT_RETRY_AT)), row.get(VERSION, long.class));
        restore(event, row, kind);
        return event;
    }

    /** 从行状态恢复聚合内部状态；只在这里做一次性赋值，业务代码不得调用。 */
    private void restore(OutboxEvent event, Record row, EventKind kind) {
        event.restoreFrom(OutboxState.valueOf(row.get(STATUS, String.class)),
                row.get(ATTEMPTS, int.class),
                row.get(LEASE_OWNER, String.class),
                instant(row.get(LEASE_UNTIL)),
                instant(row.get(PUBLISHED_AT)),
                row.get(LAST_ERROR, String.class));
    }



    /**
     * 动态表/字段没有列元数据，jOOQ 只能按声明类型强转：DATETIME(6) 实际回来的是
     * {@code java.sql.Timestamp}，一旦声明成 {@code LocalDateTime} 就只在**连真库时**抛
     * ClassCastException。内存替身里做过 Timestamp 归一，所以这条缺陷在 106 例单测里全绿。
     */
    private static Instant instant(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDateTime local) {
            return local.toInstant(ZoneOffset.UTC);
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            return timestamp.toInstant();
        }
        throw new IllegalStateException("outbox 时间列类型不认识: " + value.getClass().getName());
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

}
