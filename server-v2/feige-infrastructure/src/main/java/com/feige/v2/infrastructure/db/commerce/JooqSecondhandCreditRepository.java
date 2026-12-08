package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.instant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireInstant;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.port.SecondhandCreditRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code secondhand_credit_score} / {@code secondhand_credit_event} 的 jOOQ 仓储。
 *
 * <p>幂等在库层收口：{@code uk_credit_event_dedupe(tenant_id, dedupe_key)} 让事件重放
 * 落不进第二行。事件先以 {@code applied_at IS NULL} 登记，应用服务在同一事务内完成
 * 分值 version CAS 和状态迁移；任一步失败都回滚，重投继续处理该待应用事实。
 */
public final class JooqSecondhandCreditRepository implements SecondhandCreditRepository {

    private static final Table<?> SCORES = table(name("secondhand_credit_score"));
    private static final Table<?> EVENTS = table(name("secondhand_credit_event"));

    private static final Field<byte[]> SCORE_ID = field(name("secondhand_credit_score", "id"), byte[].class);
    private static final Field<Long> SCORE_TENANT = field(name("secondhand_credit_score", "tenant_id"), Long.class);
    private static final Field<byte[]> SCORE_USER = field(name("secondhand_credit_score", "user_id"), byte[].class);
    private static final Field<Integer> SCORE_VALUE = field(name("secondhand_credit_score", "score"), Integer.class);
    private static final Field<Long> SCORE_VERSION =
            field(name("secondhand_credit_score", "version"), Long.class);
    private static final Field<java.time.LocalDateTime> SCORE_UPDATED_AT =
            field(name("secondhand_credit_score", "updated_at"), java.time.LocalDateTime.class);
    // 交叉复查（2026-11-07）补列：V41 里 created_at NOT NULL 无默认，插入缺列 = 仲裁线
    // 新 IT 的 5 个 "Field 'created_at' doesn't have a default value" 的根因。
    private static final Field<java.time.LocalDateTime> SCORE_CREATED_AT =
            field(name("secondhand_credit_score", "created_at"), java.time.LocalDateTime.class);

    private static final Field<byte[]> EVENT_ID = field(name("secondhand_credit_event", "id"), byte[].class);
    private static final Field<Long> EVENT_TENANT = field(name("secondhand_credit_event", "tenant_id"), Long.class);
    private static final Field<byte[]> EVENT_USER = field(name("secondhand_credit_event", "user_id"), byte[].class);
    private static final Field<Integer> EVENT_DELTA = field(name("secondhand_credit_event", "delta"), Integer.class);
    private static final Field<String> EVENT_REASON =
            field(name("secondhand_credit_event", "reason_code"), String.class);
    private static final Field<String> EVENT_SOURCE_TYPE =
            field(name("secondhand_credit_event", "source_type"), String.class);
    private static final Field<String> EVENT_SOURCE_REF =
            field(name("secondhand_credit_event", "source_ref"), String.class);
    private static final Field<String> EVENT_DEDUPE =
            field(name("secondhand_credit_event", "dedupe_key"), String.class);
    private static final Field<Integer> EVENT_RULE_VERSION =
            field(name("secondhand_credit_event", "rule_version"), Integer.class);
    private static final Field<java.time.LocalDateTime> EVENT_CREATED_AT =
            field(name("secondhand_credit_event", "created_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> EVENT_APPLIED_AT =
            field(name("secondhand_credit_event", "applied_at"), java.time.LocalDateTime.class);

    private final DSLContext dsl;

    public JooqSecondhandCreditRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<Score> find(long tenantId, PublicId userId) {
        Objects.requireNonNull(userId, "userId");
        return dsl.select(SCORE_VALUE, SCORE_VERSION, SCORE_UPDATED_AT)
                .from(SCORES)
                .where(SCORE_TENANT.eq(tenantId))
                .and(SCORE_USER.eq(UuidBytes.toBytes(userId.uuid())))
                .limit(1)
                .fetch(row -> new Score(userId,
                        requireColumn(row.get(SCORE_VALUE), "score", "信用分", userId),
                        requireColumn(row.get(SCORE_VERSION), "version", "信用分", userId),
                        requireInstant(row.get(SCORE_UPDATED_AT), "updated_at", "信用分", userId)))
                .stream()
                .findFirst();
    }

    @Override
    public long countEvents(long tenantId, PublicId userId) {
        Objects.requireNonNull(userId, "userId");
        Long count = dsl.selectCount()
                .from(EVENTS)
                .where(EVENT_TENANT.eq(tenantId))
                .and(EVENT_USER.eq(UuidBytes.toBytes(userId.uuid())))
                .fetchOne(0, long.class);
        return count == null ? 0L : count;
    }

    @Override
    public java.util.List<Event> findEvents(long tenantId, PublicId userId) {
        Objects.requireNonNull(userId, "userId");
        return dsl.select(EVENT_ID, EVENT_TENANT, EVENT_USER, EVENT_DELTA, EVENT_REASON,
                        EVENT_SOURCE_TYPE, EVENT_SOURCE_REF, EVENT_DEDUPE, EVENT_RULE_VERSION, EVENT_CREATED_AT)
                .from(EVENTS)
                .where(EVENT_TENANT.eq(tenantId))
                .and(EVENT_USER.eq(UuidBytes.toBytes(userId.uuid())))
                .orderBy(EVENT_CREATED_AT.asc(), EVENT_ID.asc())
                .fetch(this::mapEvent);
    }

    @Override
    public java.util.List<Event> findRecentEvents(long tenantId, PublicId userId, int limit) {
        Objects.requireNonNull(userId, "userId");
        return dsl.select(EVENT_ID, EVENT_TENANT, EVENT_USER, EVENT_DELTA, EVENT_REASON,
                        EVENT_SOURCE_TYPE, EVENT_SOURCE_REF, EVENT_DEDUPE, EVENT_RULE_VERSION, EVENT_CREATED_AT)
                .from(EVENTS)
                .where(EVENT_TENANT.eq(tenantId))
                .and(EVENT_USER.eq(UuidBytes.toBytes(userId.uuid())))
                .orderBy(EVENT_CREATED_AT.desc(), EVENT_ID.desc())
                .limit(limit)
                .fetch(this::mapEvent);
    }

    private Event mapEvent(Record row) {
        PublicId userId = requireColumn(id(row.get(EVENT_USER)), "user_id", "信用事件", row.get(EVENT_ID));
        return new Event(
                requireColumn(id(row.get(EVENT_ID)), "id", "信用事件", userId),
                requireColumn(row.get(EVENT_TENANT), "tenant_id", "信用事件", userId),
                userId,
                requireColumn(row.get(EVENT_DELTA), "delta", "信用事件", userId),
                requireColumn(row.get(EVENT_REASON), "reason_code", "信用事件", userId),
                requireColumn(row.get(EVENT_SOURCE_TYPE), "source_type", "信用事件", userId),
                requireColumn(row.get(EVENT_SOURCE_REF), "source_ref", "信用事件", userId),
                requireColumn(row.get(EVENT_DEDUPE), "dedupe_key", "信用事件", userId),
                requireColumn(row.get(EVENT_RULE_VERSION), "rule_version", "信用事件", userId),
                requireInstant(row.get(EVENT_CREATED_AT), "created_at", "信用事件", userId));
    }
    @Override
    public Optional<Score> findForUpdate(long tenantId, PublicId userId) {
        Objects.requireNonNull(userId, "userId");
        return dsl.select(SCORE_VALUE, SCORE_VERSION, SCORE_UPDATED_AT)
                .from(SCORES)
                .where(SCORE_TENANT.eq(tenantId))
                .and(SCORE_USER.eq(UuidBytes.toBytes(userId.uuid())))
                .limit(1)
                .forUpdate()
                .fetch(row -> new Score(userId,
                        requireColumn(row.get(SCORE_VALUE), "score", "信用分", userId),
                        requireColumn(row.get(SCORE_VERSION), "version", "信用分", userId),
                        requireInstant(row.get(SCORE_UPDATED_AT), "updated_at", "信用分", userId)))
                .stream()
                .findFirst();
    }

    @Override
    public Optional<Event> begin(Event event) {
        Objects.requireNonNull(event, "event");
        try {
            dsl.insertInto(EVENTS)
                    .set(EVENT_ID, UuidBytes.toBytes(event.eventId().uuid()))
                    .set(EVENT_TENANT, event.tenantId())
                    .set(EVENT_USER, UuidBytes.toBytes(event.userId().uuid()))
                    .set(EVENT_DELTA, event.delta())
                    .set(EVENT_REASON, event.reasonCode())
                    .set(EVENT_SOURCE_TYPE, event.sourceType())
                    .set(EVENT_SOURCE_REF, event.sourceRef())
                    .set(EVENT_DEDUPE, event.dedupeKey())
                    .set(EVENT_RULE_VERSION, event.ruleVersion())
                    .set(EVENT_CREATED_AT, utc(event.occurredAt()))
                    .execute();
            return Optional.of(event);
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 当前读 + 行锁串行化同一事件的并发重放；第二个应用者必须看到首个事务的最终状态。
            var rows = dsl.select(EVENT_ID, EVENT_TENANT, EVENT_USER, EVENT_DELTA, EVENT_REASON,
                            EVENT_SOURCE_TYPE, EVENT_SOURCE_REF, EVENT_DEDUPE, EVENT_RULE_VERSION,
                            EVENT_CREATED_AT, EVENT_APPLIED_AT)
                    .from(EVENTS)
                    .where(EVENT_TENANT.eq(event.tenantId()))
                    .and(EVENT_DEDUPE.eq(event.dedupeKey()))
                    .forUpdate()
                    .fetch();
            // 主键冲突不是重放：不能把未知唯一键错误吞成“已完成”。
            if (rows.isEmpty()) {
                throw ex;
            }
            Record stored = rows.getFirst();
            return instant(stored.get(EVENT_APPLIED_AT)) == null
                    ? Optional.of(mapEvent(stored)) : Optional.empty();
        }
    }

    @Override
    public boolean markApplied(long tenantId, String dedupeKey, Instant at) {
        return dsl.update(EVENTS)
                .set(EVENT_APPLIED_AT, utc(at))
                .where(EVENT_TENANT.eq(tenantId))
                .and(EVENT_DEDUPE.eq(dedupeKey))
                .and(EVENT_APPLIED_AT.isNull())
                .execute() == 1;
    }

    @Override
    public boolean updateScore(long tenantId, PublicId userId, long expectedVersion, int newScore, Instant at) {
        Objects.requireNonNull(userId, "userId");
        boolean exists = dsl.fetchExists(dsl.selectOne()
                .from(SCORES)
                .where(SCORE_TENANT.eq(tenantId))
                .and(SCORE_USER.eq(UuidBytes.toBytes(userId.uuid()))));
        if (!exists) {
            try {
                dsl.insertInto(SCORES)
                        .set(SCORE_ID, UuidBytes.toBytes(PublicId.random().uuid()))
                        .set(SCORE_TENANT, tenantId)
                        .set(SCORE_USER, UuidBytes.toBytes(userId.uuid()))
                        .set(SCORE_VALUE, newScore)
                        .set(SCORE_VERSION, 1L)
                        .set(SCORE_CREATED_AT, utc(at))
                        .set(SCORE_UPDATED_AT, utc(at))
                        .execute();
                return true;
            } catch (RuntimeException ex) {
                if (!isDuplicateKey(ex)) {
                    throw ex;
                }
                // 并发首建：按已有行的下一版本走 CAS
                return false;
            }
        }
        int affected = dsl.update(SCORES)
                .set(SCORE_VALUE, newScore)
                .set(SCORE_VERSION, expectedVersion + 1)
                .set(SCORE_UPDATED_AT, utc(at))
                .where(SCORE_TENANT.eq(tenantId))
                .and(SCORE_USER.eq(UuidBytes.toBytes(userId.uuid())))
                .and(SCORE_VERSION.eq(expectedVersion))
                .execute();
        return affected > 0;
    }
}
