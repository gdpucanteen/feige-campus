package com.feige.v2.infrastructure.db.platform;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.platform.operation.NavConfigService;
import com.feige.v2.platform.operation.NavConfigStore;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;

/**
 * {@code nav_config}（V107，GLOBAL 单行）的 jOOQ 存储：config_json 用手工拼装的
 * JsonNode 读写（与 {@code JooqForumSettingRepository} 同一口径），CAS 按 version
 * 谓词，0 行区分"首次保存"与"并发冲突"。
 *
 * <p>icon 引用媒体对象只存 {@code media:<uuid>} 文本，不存短时效签名 URL——
 * 签名由小程序启动时按需批量换取，配置表永不落过期地址。
 */
public final class JooqNavConfigRepository implements NavConfigStore {

    private static final Field<Long> ID = DSL.field(DSL.name("id"), Long.class);
    private static final Field<String> CONFIG_JSON = DSL.field(DSL.name("config_json"), String.class);
    private static final Field<Long> VERSION = DSL.field(DSL.name("version"), Long.class);
    private static final Field<String> REASON = DSL.field(DSL.name("reason"), String.class);
    private static final Field<String> UPDATED_BY = DSL.field(DSL.name("updated_by"), String.class);
    private static final Field<LocalDateTime> UPDATED_AT = DSL.field(DSL.name("updated_at"), LocalDateTime.class);

    private static final long SINGLETON_ID = 1L;
    private static final JsonMapper MAPPER = new JsonMapper();

    private final DSLContext dsl;

    public JooqNavConfigRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<StoredConfig> load() {
        var row = dsl.select(CONFIG_JSON, VERSION, UPDATED_AT)
                .from(DSL.table(DSL.name("nav_config")))
                .where(ID.eq(SINGLETON_ID))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        String json = row.get(CONFIG_JSON);
        if (json == null || json.isBlank()) {
            throw ErrorCode.INTERNAL_ERROR.of("nav_config.config_json 为 NULL，无法满足单行不变量");
        }
        return Optional.of(new StoredConfig(parse(json), Objects.requireNonNull(row.get(VERSION), "version"),
                toInstant(row.get(UPDATED_AT))));
    }

    @Override
    public long casUpdate(NavConfigService.NavConfig config, long expectedVersion, String reason,
                          String updatedBy, Instant at) {
        String json = toJson(config);
        LocalDateTime updatedAt = LocalDateTime.ofInstant(at, ZoneOffset.UTC);
        int updated = dsl.update(DSL.table(DSL.name("nav_config")))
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
        // 0 行 = 行不存在（首次保存）或版本冲突：回查区分这两种，不把"没初始化"谎报成并发冲突。
        Integer current = dsl.select(VERSION).from(DSL.table(DSL.name("nav_config")))
                .where(ID.eq(SINGLETON_ID)).limit(1).fetchOne(0, Integer.class);
        if (current == null) {
            if (expectedVersion != 0L) {
                throw ErrorCode.CONFLICT.of("导航配置尚未初始化，请以 expectedVersion=0 首次保存");
            }
            dsl.insertInto(DSL.table(DSL.name("nav_config")))
                    .set(ID, SINGLETON_ID)
                    .set(CONFIG_JSON, json)
                    .set(VERSION, 1L)
                    .set(REASON, reason)
                    .set(UPDATED_BY, updatedBy)
                    .set(UPDATED_AT, updatedAt)
                    .execute();
            return 1L;
        }
        throw ErrorCode.CONFLICT.of("导航配置并发保存冲突：期望 version=" + expectedVersion
                + "，实际 " + current);
    }

    private NavConfigService.NavConfig parse(String json) {
        try {
            JsonNode root = MAPPER.readTree(json);
            String background = textOr(root, "backgroundColor", NavConfigService.DEFAULT_BACKGROUND);
            String color = textOr(root, "color", NavConfigService.DEFAULT_COLOR);
            String selectedColor = textOr(root, "selectedColor", NavConfigService.DEFAULT_SELECTED_COLOR);
            int height = root.path("height").isInt() ? root.path("height").asInt()
                    : NavConfigService.DEFAULT_HEIGHT;
            String borderStyle = textOr(root, "borderStyle", NavConfigService.DEFAULT_BORDER_STYLE);
            int borderWidth = root.path("borderWidth").isInt() ? root.path("borderWidth").asInt()
                    : NavConfigService.DEFAULT_BORDER_WIDTH;
            String borderColor = root.path("borderColor").isTextual() ? root.path("borderColor").asText() : null;
            String borderLineStyle = textOr(root, "borderLineStyle", NavConfigService.DEFAULT_BORDER_LINE_STYLE);
            JsonNode itemsNode = root.path("items");
            java.util.List<NavConfigService.NavItem> items = new java.util.ArrayList<>();
            if (itemsNode.isArray()) {
                for (JsonNode n : itemsNode) {
                    if (!n.isObject()) {
                        throw ErrorCode.INTERNAL_ERROR.of("nav_config.items 含非对象项");
                    }
                    items.add(new NavConfigService.NavItem(
                            textOr(n, "key", null),
                            textOr(n, "label", ""),
                            textOr(n, "icon", null),
                            n.path("selectedIcon").isTextual() ? n.path("selectedIcon").asText() : null,
                            n.path("iconSize").isInt() ? n.path("iconSize").asInt() : null,
                            n.path("color").isTextual() ? n.path("color").asText() : null,
                            n.path("selectedColor").isTextual() ? n.path("selectedColor").asText() : null,
                            textOr(n, "path", null),
                            n.path("raised").asBoolean(false),
                            n.path("badge").isTextual() ? n.path("badge").asText() : null));
                }
            }
            return new NavConfigService.NavConfig(items, background, color, selectedColor, height, borderStyle,
                    borderWidth, borderColor, borderLineStyle);
        } catch (RuntimeException ex) {
            if (ex instanceof V2Exception) {
                throw ex;
            }
            throw ErrorCode.INTERNAL_ERROR.of("nav_config.config_json 解析失败：" + ex.getMessage());
        }
    }

    private String toJson(NavConfigService.NavConfig config) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("backgroundColor", config.backgroundColor());
        root.put("color", config.color());
        root.put("selectedColor", config.selectedColor());
        root.put("height", config.height());
        root.put("borderStyle", config.borderStyle());
        root.put("borderWidth", config.borderWidth());
        if (config.borderColor() != null) {
            root.put("borderColor", config.borderColor());
        }
        root.put("borderLineStyle", config.borderLineStyle());
        ArrayNode items = root.putArray("items");
        for (NavConfigService.NavItem it : config.items()) {
            ObjectNode n = items.addObject();
            n.put("key", it.key());
            n.put("label", it.label());
            n.put("icon", it.icon());
            if (it.selectedIcon() != null) {
                n.put("selectedIcon", it.selectedIcon());
            }
            if (it.iconSize() != null) {
                n.put("iconSize", it.iconSize());
            }
            if (it.color() != null) {
                n.put("color", it.color());
            }
            if (it.selectedColor() != null) {
                n.put("selectedColor", it.selectedColor());
            }
            n.put("path", it.path());
            if (it.raised()) {
                n.put("raised", true);
            }
            if (it.badge() != null) {
                n.put("badge", it.badge());
            }
        }
        try {
            return MAPPER.writeValueAsString(root);
        } catch (Exception ex) {
            throw ErrorCode.INTERNAL_ERROR.of("nav_config.config_json 序列化失败：" + ex.getMessage());
        }
    }

    private static String textOr(JsonNode node, String field, String fallback) {
        JsonNode value = node.path(field);
        return value.isTextual() ? value.asText() : fallback;
    }

    private static Instant toInstant(LocalDateTime value) {
        return value.toInstant(ZoneOffset.UTC);
    }
}
