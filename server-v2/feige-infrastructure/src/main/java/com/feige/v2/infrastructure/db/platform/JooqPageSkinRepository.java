package com.feige.v2.infrastructure.db.platform;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.platform.operation.PageSkinService;
import com.feige.v2.platform.operation.PageSkinStore;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * {@code page_skin_config}（V160，GLOBAL 单行）的 jOOQ 存储。
 *
 * <p>config_json 形如 {@code {"skins":{"feed":{"bg":"#101010"}}}}；手写 JsonNode 读写，
 * 与 {@code JooqNavConfigRepository} 同一口径。CAS 按 version 谓词，0 行回查区分
 * "未初始化"与"并发冲突"。
 */
public final class JooqPageSkinRepository implements PageSkinStore {

    private static final Field<Long> ID = DSL.field(DSL.name("id"), Long.class);
    private static final Field<String> CONFIG_JSON = DSL.field(DSL.name("config_json"), String.class);
    private static final Field<Long> VERSION = DSL.field(DSL.name("version"), Long.class);
    private static final Field<String> REASON = DSL.field(DSL.name("reason"), String.class);
    private static final Field<String> UPDATED_BY = DSL.field(DSL.name("updated_by"), String.class);
    private static final Field<LocalDateTime> UPDATED_AT = DSL.field(DSL.name("updated_at"), LocalDateTime.class);

    private static final long SINGLETON_ID = 1L;
    private static final JsonMapper MAPPER = new JsonMapper();

    private final DSLContext dsl;

    public JooqPageSkinRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<StoredSkins> load() {
        var row = dsl.select(CONFIG_JSON, VERSION, UPDATED_AT)
                .from(DSL.table(DSL.name("page_skin_config")))
                .where(ID.eq(SINGLETON_ID))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        String json = row.get(CONFIG_JSON);
        if (json == null || json.isBlank()) {
            throw ErrorCode.INTERNAL_ERROR.of("page_skin_config.config_json 为 NULL，无法满足单行不变量");
        }
        return Optional.of(new StoredSkins(parse(json),
                Objects.requireNonNull(row.get(VERSION), "version"), toInstant(row.get(UPDATED_AT))));
    }

    @Override
    public long casUpdate(Map<String, Map<String, String>> skins, long expectedVersion, String reason,
                          String updatedBy, Instant at) {
        String json = toJson(skins);
        LocalDateTime updatedAt = LocalDateTime.ofInstant(at, ZoneOffset.UTC);
        int updated = dsl.update(DSL.table(DSL.name("page_skin_config")))
                .set(CONFIG_JSON, json)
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
        Integer current = dsl.select(VERSION).from(DSL.table(DSL.name("page_skin_config")))
                .where(ID.eq(SINGLETON_ID)).limit(1).fetchOne(0, Integer.class);
        if (current == null) {
            if (expectedVersion != 0L) {
                throw ErrorCode.CONFLICT.of("页面皮肤配置尚未初始化，请以 expectedVersion=0 首次保存");
            }
            dsl.insertInto(DSL.table(DSL.name("page_skin_config")))
                    .set(ID, SINGLETON_ID)
                    .set(CONFIG_JSON, json)
                    .set(VERSION, 1L)
                    .set(REASON, reason)
                    .set(UPDATED_BY, updatedBy)
                    .set(UPDATED_AT, updatedAt)
                    .execute();
            return 1L;
        }
        throw ErrorCode.CONFLICT.of("页面皮肤并发保存冲突：期望 version=" + expectedVersion + "，实际 " + current);
    }

    private Map<String, Map<String, String>> parse(String json) {
        try {
            JsonNode root = MAPPER.readTree(json);
            JsonNode skinsNode = root.path("skins");
            if (!skinsNode.isObject()) {
                throw ErrorCode.INTERNAL_ERROR.of("page_skin_config.config_json 缺少 skins 对象");
            }
            Map<String, Map<String, String>> skins = new LinkedHashMap<>();
            for (var page : skinsNode.properties()) {
                if (!page.getValue().isObject()) {
                    throw ErrorCode.INTERNAL_ERROR.of("page_skin_config.skins." + page.getKey() + " 不是对象");
                }
                Map<String, String> tokens = new LinkedHashMap<>();
                for (var token : page.getValue().properties()) {
                    if (!token.getValue().isTextual()) {
                        throw ErrorCode.INTERNAL_ERROR.of(
                                "page_skin_config.skins." + page.getKey() + "." + token.getKey() + " 不是字符串");
                    }
                    tokens.put(token.getKey(), token.getValue().asText());
                }
                skins.put(page.getKey(), Map.copyOf(tokens));
            }
            return Map.copyOf(skins);
        } catch (RuntimeException ex) {
            if (ex instanceof V2Exception) {
                throw ex;
            }
            throw ErrorCode.INTERNAL_ERROR.of("page_skin_config.config_json 解析失败：" + ex.getMessage());
        }
    }

    private String toJson(Map<String, Map<String, String>> skins) {
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode skinsNode = root.putObject("skins");
        for (Map.Entry<String, Map<String, String>> page : skins.entrySet()) {
            ObjectNode pageNode = skinsNode.putObject(page.getKey());
            for (Map.Entry<String, String> token : page.getValue().entrySet()) {
                pageNode.put(token.getKey(), token.getValue());
            }
        }
        try {
            return MAPPER.writeValueAsString(root);
        } catch (Exception ex) {
            throw ErrorCode.INTERNAL_ERROR.of("page_skin_config.config_json 序列化失败：" + ex.getMessage());
        }
    }

    private static Instant toInstant(LocalDateTime value) {
        return value.toInstant(ZoneOffset.UTC);
    }
}
