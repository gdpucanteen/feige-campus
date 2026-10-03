package com.feige.v2.infrastructure.db.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.platform.operation.ForumSettingStore;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * {@code forum_setting}（V52，GLOBAL 单行）的 jOOQ 存储：settings_json 用手工拼装的
 * JsonNode 读写（与 {@code JooqSecondhandGlobalSettingRepository} 同一口径），
 * CAS 按 version 谓词，0 行区分"首次保存"与"并发冲突"。
 */
public final class JooqForumSettingRepository implements ForumSettingStore {

    private static final Field<Long> ID = DSL.field(DSL.name("id"), Long.class);
    private static final Field<String> SETTINGS_JSON = DSL.field(DSL.name("settings_json"), String.class);
    private static final Field<Long> VERSION = DSL.field(DSL.name("version"), Long.class);
    private static final Field<String> REASON = DSL.field(DSL.name("reason"), String.class);
    private static final Field<String> UPDATED_BY = DSL.field(DSL.name("updated_by"), String.class);
    private static final Field<LocalDateTime> UPDATED_AT = DSL.field(DSL.name("updated_at"), LocalDateTime.class);

    private static final long SINGLETON_ID = 1L;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final DSLContext dsl;

    public JooqForumSettingRepository(DSLContext dsl) {
        this.dsl = java.util.Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<StoredSettings> load() {
        var row = dsl.select(SETTINGS_JSON, VERSION, UPDATED_AT)
                .from(DSL.table(DSL.name("forum_setting")))
                .where(ID.eq(SINGLETON_ID))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        String json = row.get(SETTINGS_JSON);
        if (json == null || json.isBlank()) {
            throw ErrorCode.INTERNAL_ERROR.of("forum_setting.settings_json 为 NULL，无法满足单行不变量");
        }
        return Optional.of(new StoredSettings(parse(json), Objects.requireNonNull(row.get(VERSION), "version"),
                toInstant(row.get(UPDATED_AT))));
    }

    @Override
    public long casUpdate(Map<String, Object> values, long expectedVersion, String reason, String updatedBy,
                          Instant at) {
        String json = toJson(values);
        LocalDateTime updatedAt = LocalDateTime.ofInstant(at, ZoneOffset.UTC);
        int updated = dsl.update(DSL.table(DSL.name("forum_setting")))
                .set(SETTINGS_JSON, json)
                .set(VERSION, expectedVersion + 1)
                .set(REASON, reason)
                .set(UPDATED_BY, updatedBy)
                .set(UPDATED_AT, updatedAt)
                .where(ID.eq(SINGLETON_ID))
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (updated > 0) {
            return expectedVersion + 1;
        }
        // 0 行 = 行不存在（首次保存）或版本冲突：回查区分这两种，不把"没初始化"谎报成并发冲突。
        Integer current = dsl.select(VERSION).from(DSL.table(DSL.name("forum_setting")))
                .where(ID.eq(SINGLETON_ID)).limit(1).fetchOne(0, Integer.class);
        if (current == null) {
            if (expectedVersion != 0L) {
                throw ErrorCode.CONFLICT.of("论坛设置尚未初始化，请以 expectedVersion=0 首次保存");
            }
            dsl.insertInto(DSL.table(DSL.name("forum_setting")))
                    .set(ID, SINGLETON_ID)
                    .set(SETTINGS_JSON, json)
                    .set(VERSION, 1L)
                    .set(REASON, reason)
                    .set(UPDATED_BY, updatedBy)
                    .set(UPDATED_AT, updatedAt)
                    .execute();
            return 1L;
        }
        throw ErrorCode.CONFLICT.of("论坛设置并发保存冲突：期望 version=" + expectedVersion
                + "，实际 " + current);
    }

    private Map<String, Object> parse(String json) {
        try {
            JsonNode root = MAPPER.readTree(json);
            Map<String, Object> values = new LinkedHashMap<>();
            var fields = root.fields();
            while (fields.hasNext()) {
                var field = fields.next();
                values.put(field.getKey(), field.getValue().asLong());
            }
            return values;
        } catch (Exception ex) {
            throw ErrorCode.INTERNAL_ERROR.of("forum_setting.settings_json 解析失败：" + ex.getMessage());
        }
    }

    private String toJson(Map<String, Object> values) {
        ObjectNode root = MAPPER.createObjectNode();
        values.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> root.put(entry.getKey(), ((Number) entry.getValue()).longValue()));
        try {
            return MAPPER.writeValueAsString(root);
        } catch (Exception ex) {
            throw ErrorCode.INTERNAL_ERROR.of("forum_setting.settings_json 序列化失败：" + ex.getMessage());
        }
    }

    private static Instant toInstant(LocalDateTime value) {
        return value.toInstant(ZoneOffset.UTC);
    }
}
