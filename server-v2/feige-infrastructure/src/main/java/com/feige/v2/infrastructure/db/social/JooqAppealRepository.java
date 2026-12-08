package com.feige.v2.infrastructure.db.social;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.Appeal;
import com.feige.v2.social.port.AppealRepository;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code content_appeal}（V185）的 jOOQ 仓储：keyset 分页两口径（本人列表 id 倒序、
 * 管理队列 (due_at,id) 复合升序），CAS 终态写。
 */
public final class JooqAppealRepository implements AppealRepository {

    private static final Table<?> APPEAL = table(name("content_appeal"));

    private static final Field<byte[]> ID = field(name("content_appeal", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("content_appeal", "tenant_id"), Long.class);
    private static final Field<String> TARGET_TYPE = field(name("content_appeal", "target_type"), String.class);
    private static final Field<byte[]> TARGET_ID = field(name("content_appeal", "target_id"), byte[].class);
    private static final Field<byte[]> APPELLANT_ID = field(name("content_appeal", "appellant_id"), byte[].class);
    private static final Field<String> ORIGINAL_STATE =
            field(name("content_appeal", "original_state"), String.class);
    private static final Field<String> REASON = field(name("content_appeal", "reason"), String.class);
    private static final Field<String> STATE = field(name("content_appeal", "state"), String.class);
    private static final Field<byte[]> DECIDED_BY = field(name("content_appeal", "decided_by"), byte[].class);
    private static final Field<LocalDateTime> DECIDED_AT =
            field(name("content_appeal", "decided_at"), LocalDateTime.class);
    private static final Field<String> DECISION_REASON =
            field(name("content_appeal", "decision_reason"), String.class);
    private static final Field<LocalDateTime> DUE_AT = field(name("content_appeal", "due_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("content_appeal", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT =
            field(name("content_appeal", "updated_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("content_appeal", "version"), Long.class);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, TARGET_TYPE, TARGET_ID, APPELLANT_ID,
            ORIGINAL_STATE, REASON, STATE, DECIDED_BY, DECIDED_AT, DECISION_REASON, DUE_AT, CREATED_AT,
            UPDATED_AT, VERSION};

    private final DSLContext dsl;

    public JooqAppealRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public void insert(Appeal appeal) {
        dsl.insertInto(APPEAL)
                .set(ID, UuidBytes.toBytes(appeal.id().uuid()))
                .set(TENANT_ID, appeal.tenantId())
                .set(TARGET_TYPE, appeal.targetType().name())
                .set(TARGET_ID, UuidBytes.toBytes(appeal.targetId().uuid()))
                .set(APPELLANT_ID, UuidBytes.toBytes(appeal.appellantId().uuid()))
                .set(ORIGINAL_STATE, appeal.originalState())
                .set(REASON, appeal.reason())
                .set(STATE, appeal.status().name())
                .set(DUE_AT, utc(appeal.dueAt()))
                .set(CREATED_AT, utc(appeal.createdAt()))
                .set(UPDATED_AT, utc(appeal.updatedAt() == null ? appeal.createdAt() : appeal.updatedAt()))
                .set(VERSION, appeal.version())
                .execute();
    }

    @Override
    public Optional<Appeal> findById(PublicId appealId) {
        Record row = dsl.select(COLUMNS).from(APPEAL)
                .where(ID.eq(UuidBytes.toBytes(appealId.uuid())))
                .limit(1).fetchOne();
        return row == null ? Optional.empty() : Optional.of(map(row));
    }

    @Override
    public Optional<Appeal> findOpenByTarget(long tenantId, Appeal.TargetType targetType, PublicId targetId) {
        Record row = dsl.select(COLUMNS).from(APPEAL)
                .where(TENANT_ID.eq(tenantId))
                .and(TARGET_TYPE.eq(targetType.name()))
                .and(TARGET_ID.eq(UuidBytes.toBytes(targetId.uuid())))
                .and(STATE.eq("OPEN"))
                .limit(1).fetchOne();
        return row == null ? Optional.empty() : Optional.of(map(row));
    }

    @Override
    public com.feige.v2.kernel.pagination.CursorPage<Appeal> pageByAppellant(long tenantId, PublicId appellantId,
                                                                            String cursor, int limit) {
        List<org.jooq.Condition> conditions = new ArrayList<>();
        conditions.add(TENANT_ID.eq(tenantId));
        conditions.add(APPELLANT_ID.eq(UuidBytes.toBytes(appellantId.uuid())));
        if (cursor != null && !cursor.isBlank()) {
            conditions.add(ID.lt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        }
        List<Record> rows = dsl.select(COLUMNS).from(APPEAL)
                .where(conditions)
                .orderBy(ID.desc())
                .limit(limit + 1L)
                .fetch();
        List<Appeal> fetched = rows.stream().map(this::map).toList();
        return com.feige.v2.infrastructure.db.social.SocialValues.pageOf(fetched, limit,
                appeal -> appeal.id().value());
    }

    @Override
    public com.feige.v2.kernel.pagination.CursorPage<Appeal> pageOpenByDue(long tenantId, String cursor, int limit) {
        List<org.jooq.Condition> conditions = new ArrayList<>();
        conditions.add(TENANT_ID.eq(tenantId));
        conditions.add(STATE.eq("OPEN"));
        if (cursor != null && !cursor.isBlank()) {
            // (due_at 微秒, id) 复合 keyset：同刻申诉按 id 决胜。
            int sep = cursor.indexOf(':');
            if (sep <= 0 || sep == cursor.length() - 1) {
                throw ErrorCode.VALIDATION_FAILED.of("申诉队列游标格式非法（应为 epochMicros:id）");
            }
            java.time.Instant due = java.time.Instant.ofEpochSecond(
                    Long.parseLong(cursor.substring(0, sep)) / 1_000_000L,
                    Long.parseLong(cursor.substring(0, sep)) % 1_000_000L * 1_000L);
            PublicId tail = PublicId.parse(cursor.substring(sep + 1));
            conditions.add(DUE_AT.gt(utc(due))
                    .or(DUE_AT.eq(utc(due)).and(ID.gt(UuidBytes.toBytes(tail.uuid())))));
        }
        List<Record> rows = dsl.select(COLUMNS).from(APPEAL)
                .where(conditions)
                .orderBy(DUE_AT.asc(), ID.asc())
                .limit(limit + 1L)
                .fetch();
        List<Appeal> fetched = rows.stream().map(this::map).toList();
        return SocialValues.pageOf(fetched, limit,
                appeal -> appeal.dueAt().toEpochMilli() * 1000 + ":" + appeal.id().value());
    }

    @Override
    public void update(Appeal appeal, long expectedVersion) {
        int affected = dsl.update(APPEAL)
                .set(STATE, appeal.status().name())
                .set(DECIDED_BY, UuidBytes.toBytes(appeal.decidedBy().map(PublicId::uuid).orElse(null)))
                .set(DECIDED_AT, utc(appeal.decidedAt().orElse(null)))
                .set(DECISION_REASON, appeal.decisionReason().orElse(null))
                .set(UPDATED_AT, utc(java.time.Instant.now()))
                .set(VERSION, expectedVersion + 1)
                .where(ID.eq(UuidBytes.toBytes(appeal.id().uuid())))
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("申诉乐观锁冲突：期望 version=" + expectedVersion);
        }
    }

    // ---------------------------------------------------------------- 内部

    private static java.time.LocalDateTime utc(Instant instant) {
        return instant == null ? null
                : LocalDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
    }

    private Appeal map(Record row) {
        PublicId appealId = requireId(UuidBytes.fromBytes(row.get(ID)));
        return Appeal.restore(appealId,
                requireColumn(row.get(TENANT_ID), "tenant_id", appealId),
                targetTypeOf(row.get(TARGET_TYPE), appealId),
                requireId(UuidBytes.fromBytes(row.get(TARGET_ID))),
                requireId(UuidBytes.fromBytes(row.get(APPELLANT_ID))),
                requireColumn(row.get(ORIGINAL_STATE), "original_state", appealId),
                requireColumn(row.get(REASON), "reason", appealId),
                statusOf(row.get(STATE), appealId),
                idOrNull(row.get(DECIDED_BY)),
                instantOrNull(row.get(DECIDED_AT)),
                row.get(DECISION_REASON),
                requireInstant(row.get(DUE_AT), "due_at", appealId),
                requireInstant(row.get(CREATED_AT), "created_at", appealId),
                instantOrNull(row.get(UPDATED_AT)),
                requireColumn(row.get(VERSION), "version", appealId));
    }

    private static PublicId requireId(java.util.UUID uuid) {
        if (uuid == null) {
            throw ErrorCode.INTERNAL_ERROR.of("申诉主键列为 NULL，无法满足聚合非空不变量");
        }
        return PublicId.of(uuid);
    }

    private static PublicId idOrNull(byte[] raw) {
        return raw == null ? null : PublicId.of(UuidBytes.fromBytes(raw));
    }

    private static Appeal.TargetType targetTypeOf(String raw, PublicId appealId) {
        if (raw == null) {
            throw ErrorCode.INTERNAL_ERROR.of("申诉 " + appealId + " 的 target_type 列为 NULL");
        }
        return Appeal.TargetType.valueOf(raw);
    }

    private static Appeal.Status statusOf(String raw, PublicId appealId) {
        if (raw == null) {
            throw ErrorCode.INTERNAL_ERROR.of("申诉 " + appealId + " 的 state 列为 NULL");
        }
        try {
            return Appeal.Status.valueOf(raw);
        } catch (IllegalArgumentException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("申诉 " + appealId + " 的 state 列出现未知值: " + raw);
        }
    }

    private static <T> T requireColumn(T value, String column, PublicId appealId) {
        if (value == null) {
            throw ErrorCode.INTERNAL_ERROR.of("申诉 " + appealId + " 的 " + column
                    + " 列为 NULL，无法满足聚合非空不变量");
        }
        return value;
    }

    private static Instant requireInstant(LocalDateTime value, String column, PublicId appealId) {
        if (value == null) {
            throw ErrorCode.INTERNAL_ERROR.of("申诉 " + appealId + " 的 " + column + " 列为 NULL");
        }
        return value.toInstant(java.time.ZoneOffset.UTC);
    }

    private static Instant instantOrNull(LocalDateTime value) {
        return value == null ? null : value.toInstant(java.time.ZoneOffset.UTC);
    }
}