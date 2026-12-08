package com.feige.v2.infrastructure.db.content;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;

import com.feige.v2.content.port.TopicQueryPort;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@code topic} / {@code content_topic} 的 jOOQ 读适配器（话题系统 v1）。
 *
 * <p>排序与游标：id 倒序（UUIDv7 时间序，新话题在前），cursor = 上一页最后一个话题 ID。
 * {@code contentCount} 用相关子查询 COUNT——只作广场展示，刻意不作为排序键，
 * 避免计数随发布抖动导致同一页之间出现跳行/重复。
 */
public final class JooqTopicQueryAdapter implements TopicQueryPort {

    private static final Table<?> TOPIC = DSL.table(name("topic"));
    private static final Table<?> CONTENT_TOPIC = DSL.table(name("content_topic"));

    private static final Field<byte[]> ID = field(name("topic", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("topic", "tenant_id"), Long.class);
    private static final Field<String> NAME = field(name("topic", "name"), String.class);
    private static final Field<String> STATE = field(name("topic", "state"), String.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("topic", "created_at"), LocalDateTime.class);

    private static final Field<Long> LINK_TENANT = field(name("content_topic", "tenant_id"), Long.class);
    private static final Field<byte[]> LINK_TOPIC = field(name("content_topic", "topic_id"), byte[].class);

    private final DSLContext dsl;

    public JooqTopicQueryAdapter(DSLContext dsl) {
        this.dsl = java.util.Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public CursorPage<TopicSummary> listActive(long tenantId, String cursor, int limit) {
        var condition = TENANT_ID.eq(tenantId).and(STATE.eq("ACTIVE"));
        if (cursor != null && !cursor.isBlank()) {
            condition = condition.and(ID.lt(UuidBytes.toBytes(PublicId.parse(cursor).uuid())));
        }
        int bounded = Math.max(1, limit);
        Field<Integer> contentCount = usageCount(tenantId);
        List<? extends Record> fetched = dsl.select(ID, NAME, CREATED_AT, contentCount)
                .from(TOPIC)
                .where(condition)
                .groupBy(ID, NAME, CREATED_AT)
                .orderBy(ID.desc())
                .limit(bounded + 1)
                .fetch();
        List<TopicSummary> items = fetched.stream().limit(bounded)
                .map(row -> toSummary(row, contentCount)).toList();
        String nextCursor = fetched.size() > bounded
                ? PublicId.parse(UuidBytes.toString(java.util.Objects.requireNonNull(
                        fetched.get(bounded - 1).get(ID), "topic.id"))).value()
                : null;
        return new CursorPage<>(items, nextCursor, fetched.size() > bounded);
    }

    @Override
    public Optional<TopicSummary> findActive(long tenantId, PublicId topicId) {
        Field<Integer> contentCount = usageCount(tenantId);
        return dsl.select(ID, NAME, CREATED_AT, contentCount)
                .from(TOPIC)
                .where(TENANT_ID.eq(tenantId))
                .and(STATE.eq("ACTIVE"))
                .and(ID.eq(UuidBytes.toBytes(topicId.uuid())))
                .groupBy(ID, NAME, CREATED_AT)
                .fetchOptional(row -> toSummary(row, contentCount));
    }

    @Override
    public List<TopicSummary> findActiveByIds(long tenantId, java.util.Collection<PublicId> topicIds) {
        if (topicIds == null || topicIds.isEmpty()) {
            return List.of();
        }
        List<byte[]> ids = topicIds.stream().distinct()
                .map(id -> UuidBytes.toBytes(id.uuid()))
                .toList();
        Field<Integer> contentCount = usageCount(tenantId);
        return dsl.select(ID, NAME, CREATED_AT, contentCount)
                .from(TOPIC)
                .where(TENANT_ID.eq(tenantId))
                .and(STATE.eq("ACTIVE"))
                .and(ID.in(ids))
                .groupBy(ID, NAME, CREATED_AT)
                .fetch(row -> toSummary(row, contentCount));
    }

    @Override
    public boolean createIfActiveAbsent(long tenantId, String name) {
        // V63 加了 uk_topic_tenant_name 唯一键：并发创建时后到者撞键 → 读回既有行。
        // 先查后插保留作为快速路径（避免不必要的异常），撞键兜底消除 TOCTOU 窗口。
        if (findActiveByName(tenantId, name).isPresent()) {
            return false;
        }
        try {
            dsl.insertInto(TOPIC)
                    .set(ID, UuidBytes.toBytes(PublicId.random().uuid()))
                    .set(TENANT_ID, tenantId)
                    .set(NAME, name)
                    .set(STATE, "ACTIVE")
                    .set(CREATED_AT, LocalDateTime.now(java.time.ZoneOffset.UTC))
                    .execute();
            return true;
        } catch (RuntimeException ex) {
            // 撞 uk_topic_tenant_name = 并发窗口内另一请求已创建同名话题：幂等空操作
            if (!com.feige.v2.infrastructure.db.DuplicateKeys.isDuplicateKey(ex)) {
                throw ex;
            }
            return false;
        }
    }

    @Override
    public Optional<TopicSummary> findActiveByName(long tenantId, String name) {
        Field<Integer> contentCount = usageCount(tenantId);
        return dsl.select(ID, NAME, CREATED_AT, contentCount)
                .from(TOPIC)
                .where(TENANT_ID.eq(tenantId))
                .and(STATE.eq("ACTIVE"))
                .and(NAME.eq(name))
                .groupBy(ID, NAME, CREATED_AT)
                .fetchOptional(row -> toSummary(row, contentCount));
    }

    @Override
    public Optional<TopicSummary> renameActive(long tenantId, PublicId topicId, String name) {
        // 租户 + ACTIVE 双谓词都在 UPDATE 里：跨租户/已停用的话题改名等于无操作（empty），
        // 不给"先查后改"留 TOCTOU 窗口。
        int updated;
        try {
            updated = dsl.update(TOPIC)
                    .set(NAME, name)
                    .where(TENANT_ID.eq(tenantId))
                    .and(STATE.eq("ACTIVE"))
                    .and(ID.eq(UuidBytes.toBytes(topicId.uuid())))
                    .execute();
        } catch (RuntimeException ex) {
            // 撞 uk_topic_tenant_name = 已有 ACTIVE 同名话题：按端口契约转领域冲突，不让 SQL 裸穿。
            if (!com.feige.v2.infrastructure.db.DuplicateKeys.isDuplicateKey(ex)) {
                throw ex;
            }
            throw com.feige.v2.kernel.error.ErrorCode.CONFLICT.of("同名话题已存在: " + name);
        }
        if (updated == 0) {
            return Optional.empty();
        }
        return findActive(tenantId, topicId);
    }

    @Override
    public boolean archiveActive(long tenantId, PublicId topicId) {
        int updated = dsl.update(TOPIC)
                .set(STATE, "ARCHIVED")
                .where(TENANT_ID.eq(tenantId))
                .and(STATE.eq("ACTIVE"))
                .and(ID.eq(UuidBytes.toBytes(topicId.uuid())))
                .execute();
        return updated > 0;
    }

    /** 相关子查询：该话题在本租户下的内容关联数（topic.id 为外层引用）。 */
    private Field<Integer> usageCount(long tenantId) {
        return DSL.field(DSL.selectCount().from(CONTENT_TOPIC)
                        .where(LINK_TENANT.eq(tenantId))
                        .and(LINK_TOPIC.eq(ID)))
                .as("content_count");
    }

    private TopicSummary toSummary(Record row, Field<Integer> contentCount) {
        byte[] id = java.util.Objects.requireNonNull(row.get(ID), "topic.id");
        LocalDateTime createdAt = java.util.Objects.requireNonNull(row.get(CREATED_AT), "topic.created_at");
        Integer count = row.get(contentCount);
        return new TopicSummary(PublicId.parse(UuidBytes.toString(id)),
                java.util.Objects.requireNonNull(row.get(NAME), "topic.name"),
                count == null ? 0L : count.longValue(),
                createdAt.toInstant(java.time.ZoneOffset.UTC));
    }
}
