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

    static NavConfigService.NavConfig parse(String json) {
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
                            n.path("badge").isTextual() ? n.path("badge").asText() : null,
                            n.path("labelVisible").isBoolean() ? n.path("labelVisible").asBoolean() : null,
                            n.path("labelFontSize").isInt() ? n.path("labelFontSize").asInt() : null,
                            n.path("slotWidth").isInt() ? n.path("slotWidth").asInt() : null,
                            n.path("activeStyle").isTextual() ? n.path("activeStyle").asText() : null,
                            n.path("activeBgColor").isTextual() ? n.path("activeBgColor").asText() : null,
                            n.path("activeBgOpacity").isInt() ? n.path("activeBgOpacity").asInt() : null,
                            n.path("activeBorderOpacity").isInt() ? n.path("activeBorderOpacity").asInt() : null,
                            n.path("underlineWidth").isInt() ? n.path("underlineWidth").asInt() : null,
                            n.path("glowOpacity").isInt() ? n.path("glowOpacity").asInt() : null,
                            n.path("glowRadius").isInt() ? n.path("glowRadius").asInt() : null,
                            n.path("idleOpacity").isInt() ? n.path("idleOpacity").asInt() : null,
                            n.path("idleStyle").isTextual() ? n.path("idleStyle").asText() : null,
                            n.path("idleBgOpacity").isInt() ? n.path("idleBgOpacity").asInt() : null,
                            n.path("selectedIconSize").isInt() ? n.path("selectedIconSize").asInt() : null,
                            n.path("idleBgColor").isTextual() ? n.path("idleBgColor").asText() : null,
                            n.path("badgeColor").isTextual() ? n.path("badgeColor").asText() : null,
                            n.path("badgeSize").isInt() ? n.path("badgeSize").asInt() : null,
                            n.path("activeBorderColor").isTextual() ? n.path("activeBorderColor").asText() : null,
                            n.path("activeBorderWidth").isInt() ? n.path("activeBorderWidth").asInt() : null,
                            n.path("idleBorderColor").isTextual() ? n.path("idleBorderColor").asText() : null,
                            n.path("idleBorderWidth").isInt() ? n.path("idleBorderWidth").asInt() : null,
                            n.path("idleBorderOpacity").isInt() ? n.path("idleBorderOpacity").asInt() : null));
                }
            }
            return new NavConfigService.NavConfig(items, background, color, selectedColor, height, borderStyle,
                    borderWidth, borderColor, borderLineStyle, parseGlass(root.path("glass")),
                    parseSkinPolicy(root.path("skinPolicy")));
        } catch (RuntimeException ex) {
            if (ex instanceof V2Exception) {
                throw ex;
            }
            throw ErrorCode.INTERNAL_ERROR.of("nav_config.config_json 解析失败：" + ex.getMessage());
        }
    }

    /** 旧配置没有 glass/缺字段：逐项回落 DEFAULT_GLASS，不能让缺省 0 把玻璃弄成全透明。 */
    private static NavConfigService.NavGlassStyle parseGlass(JsonNode g) {
        NavConfigService.NavGlassStyle d = NavConfigService.DEFAULT_GLASS;
        if (g == null || !g.isObject()) {
            return d;
        }
        return new NavConfigService.NavGlassStyle(
                boolOr(g, "enabled", d.enabled()),
                textOr(g, "fillColor", d.fillColor()),
                intOr(g, "fillOpacity", d.fillOpacity()),
                textOr(g, "tintColor", d.tintColor()),
                intOr(g, "tintOpacity", d.tintOpacity()),
                intOr(g, "materialOpacity", d.materialOpacity()),
                intOr(g, "blur", d.blur()),
                intOr(g, "saturation", d.saturation()),
                boolOr(g, "refractionEnabled", d.refractionEnabled()),
                intOr(g, "refraction", d.refraction()),
                intOr(g, "radius", d.radius()),
                intOr(g, "sideMargin", d.sideMargin()),
                intOr(g, "bottomGap", d.bottomGap()),
                intOr(g, "borderWidth", d.borderWidth()),
                textOr(g, "borderColor", d.borderColor()),
                intOr(g, "borderOpacity", d.borderOpacity()),
                intOr(g, "highlightOpacity", d.highlightOpacity()),
                textOr(g, "hairlineColor", d.hairlineColor()),
                intOr(g, "hairlineOpacity", d.hairlineOpacity()),
                textOr(g, "shadowColor", d.shadowColor()),
                intOr(g, "shadowOpacity", d.shadowOpacity()),
                intOr(g, "shadowBlur", d.shadowBlur()),
                intOr(g, "shadowY", d.shadowY()),
                textOr(g, "activeFillColor", d.activeFillColor()),
                intOr(g, "activeFillOpacity", d.activeFillOpacity()),
                intOr(g, "activeBorderOpacity", d.activeBorderOpacity()),
                intOr(g, "activeRadius", d.activeRadius()),
                intOr(g, "activeIconScale", d.activeIconScale()),
                intOr(g, "createWidth", d.createWidth()),
                intOr(g, "createRadius", d.createRadius()),
                intOr(g, "createFillOpacity", d.createFillOpacity()),
                intOr(g, "badgeSize", d.badgeSize()),
                textOr(g, "badgeColor", d.badgeColor()),
                boolOr(g, "labelVisible", d.labelVisible()),
                intOr(g, "labelFontSize", d.labelFontSize()),
                intOr(g, "labelWeight", d.labelWeight()),
                intOr(g, "iconLabelGap", d.iconLabelGap()),
                intOr(g, "itemGap", d.itemGap()),
                intOr(g, "itemPaddingY", d.itemPaddingY()),
                intOr(g, "itemRadius", d.itemRadius()),
                textOr(g, "darkFillColor", d.darkFillColor()),
                intOr(g, "darkFillOpacity", d.darkFillOpacity()),
                textOr(g, "darkTintColor", d.darkTintColor()),
                intOr(g, "darkTintOpacity", d.darkTintOpacity()),
                textOr(g, "darkBorderColor", d.darkBorderColor()),
                intOr(g, "darkBorderOpacity", d.darkBorderOpacity()),
                textOr(g, "darkHairlineColor", d.darkHairlineColor()),
                intOr(g, "darkHairlineOpacity", d.darkHairlineOpacity()),
                textOr(g, "darkShadowColor", d.darkShadowColor()),
                intOr(g, "darkShadowOpacity", d.darkShadowOpacity()));
    }

    /** 旧配置没有 skinPolicy：回落默认（经典黑白 / 允许用户自选 / 底栏不跟随）。 */
    private static NavConfigService.NavSkinPolicy parseSkinPolicy(JsonNode node) {
        NavConfigService.NavSkinPolicy d = NavConfigService.DEFAULT_SKIN_POLICY;
        if (node == null || !node.isObject()) {
            return d;
        }
        return new NavConfigService.NavSkinPolicy(
                textOr(node, "skin", d.skin()),
                textOr(node, "policy", d.policy()),
                boolOr(node, "tabBarFollowSkin", d.tabBarFollowSkin()));
    }

    private static int intOr(JsonNode node, String field, int fallback) {
        return node.path(field).isInt() ? node.path(field).asInt() : fallback;
    }

    private static boolean boolOr(JsonNode node, String field, boolean fallback) {
        return node.path(field).isBoolean() ? node.path(field).asBoolean() : fallback;
    }

    static String toJson(NavConfigService.NavConfig config) {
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
        NavConfigService.NavSkinPolicy skin = config.skinPolicy();
        ObjectNode s = root.putObject("skinPolicy");
        s.put("skin", skin.skin());
        s.put("policy", skin.policy());
        s.put("tabBarFollowSkin", skin.tabBarFollowSkin());
        NavConfigService.NavGlassStyle glass = config.glass();
        ObjectNode g = root.putObject("glass");
        g.put("enabled", glass.enabled());
        g.put("fillColor", glass.fillColor());
        g.put("fillOpacity", glass.fillOpacity());
        g.put("tintColor", glass.tintColor());
        g.put("tintOpacity", glass.tintOpacity());
        g.put("materialOpacity", glass.materialOpacity());
        g.put("blur", glass.blur());
        g.put("saturation", glass.saturation());
        g.put("refractionEnabled", glass.refractionEnabled());
        g.put("refraction", glass.refraction());
        g.put("radius", glass.radius());
        g.put("sideMargin", glass.sideMargin());
        g.put("bottomGap", glass.bottomGap());
        g.put("borderWidth", glass.borderWidth());
        g.put("borderColor", glass.borderColor());
        g.put("borderOpacity", glass.borderOpacity());
        g.put("highlightOpacity", glass.highlightOpacity());
        g.put("hairlineColor", glass.hairlineColor());
        g.put("hairlineOpacity", glass.hairlineOpacity());
        g.put("shadowColor", glass.shadowColor());
        g.put("shadowOpacity", glass.shadowOpacity());
        g.put("shadowBlur", glass.shadowBlur());
        g.put("shadowY", glass.shadowY());
        g.put("activeFillColor", glass.activeFillColor());
        g.put("activeFillOpacity", glass.activeFillOpacity());
        g.put("activeBorderOpacity", glass.activeBorderOpacity());
        g.put("activeRadius", glass.activeRadius());
        g.put("activeIconScale", glass.activeIconScale());
        g.put("createWidth", glass.createWidth());
        g.put("createRadius", glass.createRadius());
        g.put("createFillOpacity", glass.createFillOpacity());
        g.put("badgeSize", glass.badgeSize());
        g.put("badgeColor", glass.badgeColor());
        g.put("labelVisible", glass.labelVisible());
        g.put("labelFontSize", glass.labelFontSize());
        g.put("labelWeight", glass.labelWeight());
        g.put("iconLabelGap", glass.iconLabelGap());
        g.put("itemGap", glass.itemGap());
        g.put("itemPaddingY", glass.itemPaddingY());
        g.put("itemRadius", glass.itemRadius());
        g.put("darkFillColor", glass.darkFillColor());
        g.put("darkFillOpacity", glass.darkFillOpacity());
        g.put("darkTintColor", glass.darkTintColor());
        g.put("darkTintOpacity", glass.darkTintOpacity());
        g.put("darkBorderColor", glass.darkBorderColor());
        g.put("darkBorderOpacity", glass.darkBorderOpacity());
        g.put("darkHairlineColor", glass.darkHairlineColor());
        g.put("darkHairlineOpacity", glass.darkHairlineOpacity());
        g.put("darkShadowColor", glass.darkShadowColor());
        g.put("darkShadowOpacity", glass.darkShadowOpacity());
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
            if (it.selectedIconSize() != null && it.selectedIconSize() > 0) {
                n.put("selectedIconSize", it.selectedIconSize());
            }
            if (it.idleBgColor() != null && !it.idleBgColor().isEmpty()) {
                n.put("idleBgColor", it.idleBgColor());
            }
            if (it.badgeColor() != null && !it.badgeColor().isEmpty()) {
                n.put("badgeColor", it.badgeColor());
            }
            if (it.badgeSize() != null && it.badgeSize() > 0) {
                n.put("badgeSize", it.badgeSize());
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
            if (it.labelVisible() != null && !it.labelVisible()) {
                n.put("labelVisible", false);
            }
            if (it.labelFontSize() != null) {
                n.put("labelFontSize", it.labelFontSize());
            }
            if (it.slotWidth() != null) {
                n.put("slotWidth", it.slotWidth());
            }
            // 逐项选中态此前只进了 API 响应、没落 config_json：进程重启/缓存失效后
            // 自定义形状、形状色和透明度会静默回到 inherit/默认。这里必须全量持久化。
            if (it.activeStyle() != null && !"inherit".equals(it.activeStyle())) {
                n.put("activeStyle", it.activeStyle());
            }
            if (it.activeBgColor() != null) {
                n.put("activeBgColor", it.activeBgColor());
            }
            if (it.activeBgOpacity() != null) {
                n.put("activeBgOpacity", it.activeBgOpacity());
            }
            if (it.activeBorderOpacity() != null) {
                n.put("activeBorderOpacity", it.activeBorderOpacity());
            }
            if (it.activeBorderColor() != null && !it.activeBorderColor().isEmpty()) {
                n.put("activeBorderColor", it.activeBorderColor());
            }
            if (it.activeBorderWidth() != null && it.activeBorderWidth() != 1) {
                n.put("activeBorderWidth", it.activeBorderWidth());
            }
            if (it.underlineWidth() != null) {
                n.put("underlineWidth", it.underlineWidth());
            }
            if (it.glowOpacity() != null) {
                n.put("glowOpacity", it.glowOpacity());
            }
            if (it.glowRadius() != null) {
                n.put("glowRadius", it.glowRadius());
            }
            if (it.idleOpacity() != null && it.idleOpacity() != 100) {
                n.put("idleOpacity", it.idleOpacity());
            }
            if (it.idleStyle() != null && !"none".equals(it.idleStyle())) {
                n.put("idleStyle", it.idleStyle());
            }
            if (it.idleBgOpacity() != null && it.idleStyle() != null && !"none".equals(it.idleStyle())) {
                n.put("idleBgOpacity", it.idleBgOpacity());
            }
            // 未选中形状的描边：只有真的画得出边框（宽度>0）才落键，
            // 否则每条存量槽位都会多出一串 0/null，读回虽等价但审计里分不清"运营设过没"。
            if (it.idleBorderColor() != null && !it.idleBorderColor().isEmpty()) {
                n.put("idleBorderColor", it.idleBorderColor());
            }
            if (it.idleBorderWidth() != null && it.idleBorderWidth() != 0) {
                n.put("idleBorderWidth", it.idleBorderWidth());
            }
            if (it.idleBorderOpacity() != null && it.idleBorderOpacity() != 36) {
                n.put("idleBorderOpacity", it.idleBorderOpacity());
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
