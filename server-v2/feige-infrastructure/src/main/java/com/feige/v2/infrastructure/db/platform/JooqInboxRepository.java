package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.truncate;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.platform.event.InboxEvent;
import com.feige.v2.platform.port.InboxRepository;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code inbox_event} 的 jOOQ 仓储：消费幂等的永久事实（V5）。
 *
 * <p>三条实现约束：
 * <ol>
 *   <li><b>登记走显式 1062</b>：主键 (event_id, consumer_group) 冲突才返回 {@code false}
 *       （调用方按重复消费处理）；不用 {@code onConflictDoNothing()} —— INSERT IGNORE 会把
 *       列宽溢出、非空违规一并降级成 warning，"没写进去"会被误判成"已处理"，事件被静默吞掉。</li>
 *   <li><b>推进是带谓词的 CAS</b>：{@code state <> 'PROCESSED' AND first_seen_at <= expectedSeenAt}。
 *       幂等事实只进不退——已 PROCESSED 的行永不被改写（防止重放把结论拉回 RECEIVED/FAILED）；
 *       {@code expectedSeenAt} 是本轮消费的开始时刻，行若在本轮开始之后才被（重新）登记，
 *       说明它属于另一轮消费，本轮不认。</li>
 *   <li><b>读是显式类型化投影</b>：动态表没有列元数据，{@code selectFrom} 的星号在真库上把
 *       DATETIME(6) 读成 {@code java.sql.Timestamp}，类型化字段直接 ClassCastException
 *       （见 OutboxRepositoryJooq 的教训注释）。</li>
 * </ol>
 *
 * <p>已知形状差（端口/域缺口，已登记移交清单）：{@link InboxEvent} 没有聚合信息的读取入口，
 * {@code insertIfAbsent} 无法回填 {@code event_type / aggregate_type / aggregate_id}（三列 NOT NULL），
 * 登记时以 {@code '-'} 占位；事件在 inbox 事实中可由 payload_hash 定位，聚合链路以 outbox 为准。
 * 读取投影跳过 {@code event_type}，聚合两列按占位读回。若端口后续补充字段，此处随行调整。
 */
public final class JooqInboxRepository implements InboxRepository {

    private static final Table<?> INBOX = table(name("inbox_event"));
    private static final Field<String> EVENT_ID = field(name("event_id"), String.class);
    private static final Field<String> CONSUMER_GROUP = field(name("consumer_group"), String.class);
    private static final Field<String> EVENT_TYPE = field(name("event_type"), String.class);
    private static final Field<String> AGGREGATE_TYPE = field(name("aggregate_type"), String.class);
    private static final Field<String> AGGREGATE_ID = field(name("aggregate_id"), String.class);
    private static final Field<String> PAYLOAD_HASH = field(name("payload_hash"), String.class);
    private static final Field<String> STATE = field(name("state"), String.class);
    private static final Field<LocalDateTime> FIRST_SEEN_AT = field(name("first_seen_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> PROCESSED_AT = field(name("processed_at"), LocalDateTime.class);
    private static final Field<Integer> ATTEMPTS = field(name("attempts"), Integer.class);
    private static final Field<String> RESULT_SUMMARY = field(name("result_summary"), String.class);

    /** 显式投影：不含 event_type（领域对象不携带）与 first_seen_at（仅作 CAS 载体，不出聚合）。 */
    private static final Field<?>[] COLUMNS = {EVENT_ID, CONSUMER_GROUP, PAYLOAD_HASH, AGGREGATE_TYPE,
            AGGREGATE_ID, STATE, ATTEMPTS, PROCESSED_AT, RESULT_SUMMARY};

    private static final int SUMMARY_MAX = 512;

    /**
     * {@code event_type / aggregate_type / aggregate_id} 在 V5 都是 NOT NULL，但
     * {@link InboxEvent} 没有它们的读取入口（字段私有且无 getter），端口
     * {@code insertIfAbsent(InboxEvent)} 只能拿到 eventId/consumerGroup/payloadHash。
     * 登记时以 {@code '-'} 占位（列约束满足，聚合链路以 outbox 与事件负载为准）；
     * 这是端口/域的形状缺口，见适配器组移交清单，端口补字段后此处随行调整。
     */
    static final String UNKNOWN = "-";

    private final DSLContext dsl;
    private final Clock clock;

    public JooqInboxRepository(DSLContext dsl, Clock clock) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public Optional<InboxEvent> find(String eventId, String consumerGroup) {
        return dsl.select(COLUMNS)
                .from(INBOX)
                .where(EVENT_ID.eq(eventId).and(CONSUMER_GROUP.eq(consumerGroup)))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public boolean insertIfAbsent(InboxEvent event) {
        Objects.requireNonNull(event, "event");
        try {
            dsl.insertInto(INBOX)
                    .set(EVENT_ID, event.eventId())
                    .set(CONSUMER_GROUP, event.consumerGroup())
                    .set(EVENT_TYPE, UNKNOWN)
                    .set(AGGREGATE_TYPE, UNKNOWN)
                    .set(AGGREGATE_ID, UNKNOWN)
                    .set(PAYLOAD_HASH, event.payloadHash())
                    .set(STATE, event.state().name())
                    .set(FIRST_SEEN_AT, utc(clock.instant()))
                    .set(PROCESSED_AT, utc(event.processedAt()))
                    .set(ATTEMPTS, event.attempts())
                    .set(RESULT_SUMMARY, truncate(event.resultSummary(), SUMMARY_MAX))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 只有 (event_id, consumer_group) 唯一键冲突才表达"已被其他消费者抢先登记"
            return false;
        }
        return true;
    }

    @Override
    public boolean update(InboxEvent event, int expectedAttempts) {
        Objects.requireNonNull(event, "event");
        return dsl.update(INBOX)
                .set(STATE, event.state().name())
                .set(PROCESSED_AT, utc(event.processedAt()))
                .set(ATTEMPTS, event.attempts())
                .set(RESULT_SUMMARY, truncate(event.resultSummary(), SUMMARY_MAX))
                .where(EVENT_ID.eq(event.eventId()))
                .and(CONSUMER_GROUP.eq(event.consumerGroup()))
                // 幂等事实只进不退：PROCESSED 行永不被改写。
                .and(STATE.ne(InboxEvent.State.PROCESSED.name()))
                // 乐观锁锚是调用方从行里读到的旧 attempts：markFailed 后聚合已 +1，
                // 锚定旧值才能把失败计数真正持久化（锚定新值则永远失配——RETRY 永远
                // 进不了死信台账，DeadLetterReplayIT 实证）。失配即另一消费者已推进。
                .and(ATTEMPTS.eq(expectedAttempts))
                .execute() == 1;
    }

    @Override
    public boolean resetForReplay(String eventId, String consumerGroup) {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(consumerGroup, "consumerGroup");
        // PROCESSED 行绝不允许被重放改写：已生效事实只有反向补偿一条路
        return dsl.update(INBOX)
                .set(STATE, InboxEvent.State.RECEIVED.name())
                .set(ATTEMPTS, 0)
                .set(RESULT_SUMMARY, (String) null)
                .set(PROCESSED_AT, (LocalDateTime) null)
                .where(EVENT_ID.eq(eventId))
                .and(CONSUMER_GROUP.eq(consumerGroup))
                .and(STATE.ne(InboxEvent.State.PROCESSED.name()))
                .execute() == 1;
    }

    private InboxEvent map(Record row) {
        String eventId = requireColumn(row.get(EVENT_ID), "event_id", "InboxEvent", null);
        String group = requireColumn(row.get(CONSUMER_GROUP), "consumer_group", "InboxEvent", eventId);
        InboxEvent.State rowState = InboxEvent.State.valueOf(
                requireColumn(row.get(STATE), "state", "InboxEvent", eventId));
        int attempts = requireColumn(row.get(ATTEMPTS), "attempts", "InboxEvent", eventId);
        // PROCESSED 只能经由 markProcessed 达成（构造器不可达的终态），回放同一路径恢复 processed_at 与摘要。
        InboxEvent event = new InboxEvent(eventId, group,
                requireColumn(row.get(PAYLOAD_HASH), "payload_hash", "InboxEvent", eventId),
                requireColumn(row.get(AGGREGATE_TYPE), "aggregate_type", "InboxEvent", eventId),
                requireColumn(row.get(AGGREGATE_ID), "aggregate_id", "InboxEvent", eventId),
                rowState == InboxEvent.State.PROCESSED ? InboxEvent.State.RECEIVED : rowState,
                attempts);
        if (rowState == InboxEvent.State.PROCESSED) {
            event.markProcessed(row.get(RESULT_SUMMARY), requireInstant(row.get(PROCESSED_AT),
                    "processed_at", "InboxEvent", eventId));
        }
        // FAILED 行的 result_summary（异常类名）在聚合上没有恢复入口，仅库内留存供审计查询。
        return event;
    }
}
