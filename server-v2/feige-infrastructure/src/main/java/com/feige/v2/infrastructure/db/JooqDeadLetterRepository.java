package com.feige.v2.infrastructure.db;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.feige.v2.platform.event.DeadLetterEntry;
import com.feige.v2.platform.port.DeadLetterRepository;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code dead_letter_event} 表的死信仓储（附录B Task 6：死信不得静默丢弃）。
 *
 * <p>表与 {@link DeadLetterEntry} 的两处形状差在这里折中，均以注释落地：
 * <ul>
 *   <li>主键是 {@code BINARY(16)}，而条目 id 是字符串（{@code eventId#dlq}）：按
 *       {@code UUID.nameUUIDFromBytes} 确定性映射，同一 id 永远落同一行，{@link #find} 才能按原 id 找回；</li>
 *   <li>表没有 {@code version} 列：死信状态机是线性链 OPEN(1) → REPLAYING(2) → RESOLVED/ABANDONED(3)，
 *       版本与状态一一对应，CAS 用 {@code WHERE id=? AND state=expectedStateFor(version)} 表达。</li>
 * </ul>
 */
public final class JooqDeadLetterRepository implements DeadLetterRepository {

    private static final Table<?> DEAD_LETTER = table(name("dead_letter_event"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<String> SOURCE_TABLE = field(name("source_table"), String.class);
    private static final Field<String> EVENT_ID = field(name("event_id"), String.class);
    private static final Field<String> EVENT_TYPE = field(name("event_type"), String.class);
    private static final Field<String> CONSUMER_GROUP = field(name("consumer_group"), String.class);
    private static final Field<byte[]> PAYLOAD_CIPHERTEXT = field(name("payload_ciphertext"), byte[].class);
    private static final Field<String> ERROR_CLASS = field(name("error_class"), String.class);
    private static final Field<String> ERROR_MESSAGE = field(name("error_message"), String.class);
    private static final Field<Integer> ATTEMPTS = field(name("attempts"), Integer.class);
    // 动态表/字段没有列元数据：DATETIME(6) 经驱动回来是 java.sql.Timestamp，声明成
    // LocalDateTime 会在连真库读路径上抛 ClassCastException（§2.5 同款，W5 重放 IT 实证）。
    private static final Field<Object> FIRST_FAILED_AT = field(name("first_failed_at"), Object.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<byte[]> REPLAYED_BY = field(name("replayed_by"), byte[].class);
    private static final Field<Object> REPLAYED_AT = field(name("replayed_at"), Object.class);

    private static final Field<?>[] ROW = {ID, SOURCE_TABLE, EVENT_ID, EVENT_TYPE, CONSUMER_GROUP,
            PAYLOAD_CIPHERTEXT, ERROR_CLASS, ERROR_MESSAGE, ATTEMPTS, FIRST_FAILED_AT, STATE,
            REPLAYED_BY, REPLAYED_AT};

    private static final int MESSAGE_MAX = 1024;

    private final DSLContext dsl;

    public JooqDeadLetterRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public void append(DeadLetterEntry entry) {
        dsl.insertInto(DEAD_LETTER)
                .set(ID, rowId(entry.id()))
                .set(SOURCE_TABLE, entry.sourceTable())
                .set(EVENT_ID, entry.eventId())
                .set(EVENT_TYPE, entry.eventType())
                .set(CONSUMER_GROUP, entry.consumerGroup())
                .set(PAYLOAD_CIPHERTEXT, entry.payload())
                .set(ERROR_CLASS, entry.errorClass())
                .set(ERROR_MESSAGE, truncate(entry.errorMessage()))
                .set(ATTEMPTS, entry.attempts())
                .set(FIRST_FAILED_AT, utc(entry.firstFailedAt()))
                .set(STATE, entry.state().name())
                .execute();
    }

    @Override
    public Optional<DeadLetterEntry> find(String id) {
        return Optional.ofNullable(dsl.selectFrom(DEAD_LETTER).where(ID.eq(rowId(id))).fetchOne())
                .map(JooqDeadLetterRepository::toEntry);
    }

    @Override
    public List<DeadLetterEntry> findOpen(int limit) {
        return dsl.selectFrom(DEAD_LETTER)
                .where(STATE.eq(DeadLetterEntry.State.OPEN.name()))
                .orderBy(FIRST_FAILED_AT.asc())
                .limit(limit)
                .fetch()
                .map(JooqDeadLetterRepository::toEntry);
    }

    @Override
    public boolean update(DeadLetterEntry entry, long expectedVersion) {
        var update = dsl.update(DEAD_LETTER)
                .set(STATE, entry.state().name())
                .set(REPLAYED_AT, entry.replayedAt() == null ? null : utc(entry.replayedAt()));
        if (entry.replayedBy() != null) {
            update = update.set(REPLAYED_BY, actorBytes(entry.replayedBy()));
        } else {
            // 读取/回退（NOT_IN_DLQ）/放弃时 replayedBy 为空；必须显式清空旧授权人，
            // 否则上一次 requestReplay 写入的 replayed_by 会残留到 OPEN/ABANDONED 行，
            // 让审计看起来像"已由某人授权重放"（2026-12-22 本地 abandon 复核实测）。
            update = update.setNull(REPLAYED_BY);
        }
        return update.where(ID.eq(rowId(entry.id()))
                        .and(STATE.eq(stateForVersion(expectedVersion).name())))
                .execute() == 1;
    }

    private static DeadLetterEntry toEntry(Record row) {
        return new DeadLetterEntry(
                originalId(row),
                row.get(SOURCE_TABLE),
                row.get(EVENT_ID),
                row.get(EVENT_TYPE),
                row.get(CONSUMER_GROUP),
                row.get(PAYLOAD_CIPHERTEXT),
                row.get(ERROR_CLASS),
                row.get(ERROR_MESSAGE),
                row.get(ATTEMPTS),
                instant(row.get(FIRST_FAILED_AT)),
                durableEventOf(row.get(EVENT_TYPE)),
                DeadLetterEntry.State.valueOf(row.get(STATE)),
                versionForState(DeadLetterEntry.State.valueOf(row.get(STATE))),
                actorAsString(row.get(REPLAYED_BY)),
                instant(row.get(REPLAYED_AT)));
    }

    /**
     * 死信表主键是 {@code nameUUIDFromBytes(原始业务键)} 的 BINARY(16)，读出时不能直接当业务键用：
     * {@link #find(String)} / {@link #update(DeadLetterEntry, long)} 都按原始业务键重新计算 rowId。
     * 按写入约定还原原始串：INBOX = eventId + "@" + consumerGroup；OUTBOX = eventId + "#dlq"。
     * 旧行/未知来源缺字段时回退到存储 UUID 字符串，保持只读兼容。
     */
    private static String originalId(Record row) {
        String sourceTable = row.get(SOURCE_TABLE);
        String eventId = row.get(EVENT_ID);
        String consumerGroup = row.get(CONSUMER_GROUP);
        if ("INBOX".equals(sourceTable) && eventId != null && consumerGroup != null) {
            return eventId + "@" + consumerGroup;
        }
        if ("OUTBOX".equals(sourceTable) && eventId != null) {
            return eventId + "#dlq";
        }
        return UuidBytes.toString(row.get(ID));
    }

    /**
     * durable 标志没有落列（表结构决策），由事件目录派生：资金/交易类事件的死信重放必须人工授权。
     * 未登记的 eventType（畸形负载死信）按非资金处理。
     */
    private static boolean durableEventOf(String eventType) {
        return java.util.Arrays.stream(com.feige.v2.contracts.event.EventKind.values())
                .anyMatch(kind -> kind.eventType().equals(eventType)
                        && kind.requiresDurableDelivery());
    }

    /** BINARY(16) 授权人 → UUID 字符串；NULL（从未重放）原样返回 null。 */
    private static String actorAsString(byte[] bytes) {
        return bytes == null ? null : UuidBytes.toString(bytes);
    }

    /**
     * 线性状态机下版本与状态的互推：
     * v1=OPEN、v2=REPLAYING、v3=RESOLVED/ABANDONED；超过 3 视为与任何行都不匹配（CAS 必败）。
     */
    private static DeadLetterEntry.State stateForVersion(long version) {
        if (version == 1L) {
            return DeadLetterEntry.State.OPEN;
        }
        if (version == 2L) {
            return DeadLetterEntry.State.REPLAYING;
        }
        throw new IllegalArgumentException("dead_letter_event 无 version 列，CAS 期望版本只能是 1 或 2，实际 " + version);
    }

    private static long versionForState(DeadLetterEntry.State state) {
        return switch (state) {
            case OPEN -> 1L;
            case REPLAYING -> 2L;
            case RESOLVED, ABANDONED -> 3L;
        };
    }

    private static byte[] rowId(String entryId) {
        Objects.requireNonNull(entryId, "entryId");
        return UuidBytes.toBytes(UUID.nameUUIDFromBytes(entryId.getBytes(StandardCharsets.UTF_8)));
    }

    /** 授权人通常是 PublicId（UUIDv7）字符串：原样落 BINARY(16)；其它形态确定性降级，保证不丢行。 */
    private static byte[] actorBytes(String actorId) {
        Objects.requireNonNull(actorId, "actorId");
        try {
            return UuidBytes.toBytes(UUID.fromString(actorId));
        } catch (IllegalArgumentException ex) {
            return UuidBytes.toBytes(UUID.nameUUIDFromBytes(actorId.getBytes(StandardCharsets.UTF_8)));
        }
    }

    private static String truncate(String message) {
        return message == null ? "unknown" : message.length() > MESSAGE_MAX ? message.substring(0, MESSAGE_MAX) : message;
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    /** 动态列没有元数据：DATETIME(6) 实际回来可能是 Timestamp 也可能是 LocalDateTime，双形态都接。 */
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
        throw new IllegalStateException("dead_letter_event 时间列类型不认识: " + value.getClass().getName());
    }
}
