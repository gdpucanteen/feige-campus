package com.feige.v2.infrastructure.db.platform;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.platform.port.NotificationChannelConfigPort;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code notification_channel_config}（V111，GLOBAL）的 jOOQ 实现。
 *
 * <p>读路径直接读库不缓存（投递频次低，管理端改完立即生效）；写路径是单行 upsert，
 * 写后下一次读即生效。channel_flags / field_mapping 存 JSON 文本，读出后用 Jackson 解析，
 * 解析失败按默认值兜底而不是让投递 500——配置损坏时降级到"无外部渠道"是安全方向。
 */
public final class JooqNotificationChannelConfigRepository implements NotificationChannelConfigPort {

    private static final Table<?> CONFIG = table(name("notification_channel_config"));
    private static final Field<String> KIND = field(name("kind"), String.class);
    private static final Field<String> SUBSCRIBE_TEMPLATE_ID =
            field(name("subscribe_template_id"), String.class);
    private static final Field<String> OFFICIAL_TEMPLATE_ID =
            field(name("official_template_id"), String.class);
    private static final Field<String> ROUTE_TEMPLATE = field(name("route_template"), String.class);
    private static final Field<String> CHANNEL_FLAGS = field(name("channel_flags"), String.class);
    private static final Field<String> FIELD_MAPPING = field(name("field_mapping"), String.class);
    private static final Field<String> UPDATED_BY = field(name("updated_by"), String.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);

    private static final Field<?>[] COLUMNS = {KIND, SUBSCRIBE_TEMPLATE_ID, OFFICIAL_TEMPLATE_ID,
            ROUTE_TEMPLATE, CHANNEL_FLAGS, FIELD_MAPPING, UPDATED_BY, UPDATED_AT, CREATED_AT};

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final DSLContext dsl;

    public JooqNotificationChannelConfigRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<ConfigView> findByKind(String kind) {
        if (kind == null || kind.isBlank()) {
            return Optional.empty();
        }
        return dsl.select(COLUMNS).from(CONFIG).where(KIND.eq(kind)).limit(1)
                .fetch(this::map).stream().findFirst();
    }

    @Override
    public List<ConfigView> listAll() {
        return dsl.select(COLUMNS).from(CONFIG).orderBy(KIND).fetch(this::map);
    }

    @Override
    public void upsert(String kind, String subscribeTemplateId, String officialTemplateId,
                       String routeTemplate, String channelFlagsJson, String fieldMappingJson,
                       String updatedBy) {
        if (kind == null || kind.isBlank() || kind.length() > 64) {
            throw ErrorCode.VALIDATION_FAILED.of("通知渠道配置 kind 缺失或超过 64 字符");
        }
        String flagsJson = normalizeJson(channelFlagsJson,
                "{\"subscribe\":true,\"official\":false,\"inApp\":true}");
        // P1-8：inApp 站内兜底渠道恒开（不变式）。显式关闭的写入在此响亮拒绝——管理端 UI
        // 已固定开启并明示"兜底渠道，始终开启"，API 不再存在"可写但不生效"的假开关。
        enforceInAppAlwaysOn(flagsJson);
        // 跳转页面模板的占位符没有填充者：投递侧只把 {id} 渲染成空串（delivery 不携 targetId），
        // 其余占位符原样留在链接里。写进来就是"保存成功、用户点开是坏链接"，在写入侧直接拒绝。
        enforceNoPlaceholder(routeTemplate);
        String mappingJson = normalizeJson(fieldMappingJson,
                "{\"title\":\"thing1\",\"body\":\"thing2\"}");
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        // INSERT ... ON DUPLICATE KEY UPDATE：单行配置，写后立即生效（无缓存失效动作）
        int updated = dsl.update(CONFIG)
                .set(SUBSCRIBE_TEMPLATE_ID, blankToNull(subscribeTemplateId))
                .set(OFFICIAL_TEMPLATE_ID, blankToNull(officialTemplateId))
                .set(ROUTE_TEMPLATE, blankToNull(routeTemplate))
                .set(CHANNEL_FLAGS, flagsJson)
                .set(FIELD_MAPPING, mappingJson)
                .set(UPDATED_BY, blankToNull(updatedBy))
                .set(UPDATED_AT, now)
                .where(KIND.eq(kind))
                .execute();
        if (updated == 0) {
            dsl.insertInto(CONFIG)
                    .set(KIND, kind)
                    .set(SUBSCRIBE_TEMPLATE_ID, blankToNull(subscribeTemplateId))
                    .set(OFFICIAL_TEMPLATE_ID, blankToNull(officialTemplateId))
                    .set(ROUTE_TEMPLATE, blankToNull(routeTemplate))
                    .set(CHANNEL_FLAGS, flagsJson)
                    .set(FIELD_MAPPING, mappingJson)
                    .set(UPDATED_BY, blankToNull(updatedBy))
                    .set(UPDATED_AT, now)
                    .set(CREATED_AT, now)
                    .execute();
        }
    }

    private ConfigView map(Record row) {
        return new ConfigView(
                row.get(KIND),
                row.get(SUBSCRIBE_TEMPLATE_ID),
                row.get(OFFICIAL_TEMPLATE_ID),
                row.get(ROUTE_TEMPLATE),
                parseFlags(row.get(CHANNEL_FLAGS)),
                parseMapping(row.get(FIELD_MAPPING)),
                row.get(UPDATED_BY),
                row.get(UPDATED_AT) == null ? null : row.get(UPDATED_AT).toInstant(ZoneOffset.UTC));
    }

    private static ChannelFlags parseFlags(String json) {
        try {
            JsonNode node = MAPPER.readTree(json == null ? "{}" : json);
            return new ChannelFlags(
                    node.path("subscribe").asBoolean(false),
                    node.path("official").asBoolean(false),
                    // P1-8：inApp 恒开（兜底渠道不变式）——历史/手工写入的 false 在读侧归一为 true，
                    // 不再存在"存了 false 但不执行"的假开关状态。
                    true);
        } catch (Exception failure) {
            // 配置损坏：降级到"仅站内信"，绝不让投递因配置 JSON 解析失败而 500
            return ChannelFlags.allInApp();
        }
    }

    /** P1-8：inApp 恒开不变式的写入侧强制点（读侧 parseFlags 同步归一，由单测钉死两侧）。 */
    static void enforceInAppAlwaysOn(String flagsJson) {
        try {
            if (!MAPPER.readTree(flagsJson).path("inApp").asBoolean(true)) {
                throw ErrorCode.VALIDATION_FAILED.of("inApp 为站内兜底渠道，恒开不可关闭");
            }
        } catch (com.feige.v2.kernel.error.V2Exception rethrow) {
            throw rethrow;
        } catch (Exception failure) {
            throw ErrorCode.VALIDATION_FAILED.of("渠道配置 channel_flags 不是合法 JSON");
        }
    }

    private static FieldMapping parseMapping(String json) {
        try {
            JsonNode node = MAPPER.readTree(json == null ? "{}" : json);
            String title = node.path("title").asText("thing1");
            String body = node.path("body").asText("thing2");
            return new FieldMapping(title, body);
        } catch (Exception failure) {
            return FieldMapping.defaults();
        }
    }

    private static String normalizeJson(String json, String fallback) {
        if (json == null || json.isBlank()) {
            return fallback;
        }
        try {
            // 校验是合法 JSON；原样存回（保留管理员写的形状）
            MAPPER.readTree(json);
            return json;
        } catch (Exception failure) {
            throw ErrorCode.VALIDATION_FAILED.of("渠道配置 channel_flags/field_mapping 不是合法 JSON");
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** 给适配器组装 data 用的占位符渲染：{id} → targetId。 */
    public static String renderRouteTemplate(String template, String targetId) {
        if (template == null || template.isBlank()) {
            return null;
        }
        return template.replace("{id}", targetId == null ? "" : targetId);
    }

    /**
     * 跳转页面模板不得含占位符（写入侧闸门）。
     *
     * <p>{@link #renderRouteTemplate} 的第二个入参在投递链路上恒为 {@code null}——{@code NotificationDelivery}
     * 不携带 targetId，所以 {@code {id}} 一律渲染成空串（得到 {@code /pages/order?id=} 这种坏链接），
     * 其它 {@code {xxx}} 更是原样留在链接里。与其让管理员"保存成功、用户点开 404"，不如写入即拒。
     * 需要按事件跳不同页时用事件自带的 {@code delivery.route()}（优先于本模板），本模板只承载固定页。
     */
    public static void enforceNoPlaceholder(String routeTemplate) {
        if (routeTemplate == null || routeTemplate.isBlank()) {
            return;
        }
        if (routeTemplate.indexOf('{') >= 0 || routeTemplate.indexOf('}') >= 0) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "跳转页面模板不支持占位符（投递侧不携带 targetId，{id} 会被渲染成空串）：" + routeTemplate);
        }
    }

    /** 给管理端列表返回的 JSON 形状（调试用）。 */
    static Map<String, Object> toJsonMap(ConfigView view) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("kind", view.kind());
        map.put("subscribeTemplateId", view.subscribeTemplateId());
        map.put("officialTemplateId", view.officialTemplateId());
        map.put("routeTemplate", view.routeTemplate());
        map.put("subscribe", view.flags().subscribe());
        map.put("official", view.flags().official());
        map.put("inApp", view.flags().inApp());
        map.put("titleField", view.fieldMapping().titleField());
        map.put("bodyField", view.fieldMapping().bodyField());
        map.put("updatedBy", view.updatedBy());
        map.put("updatedAt", view.updatedAt() == null ? null : view.updatedAt().toString());
        return map;
    }

    /** 供测试断言用：把 ConfigView 的 updated_at 转成 Instant（静态工具位）。 */
    static Instant updatedAt(ConfigView view) {
        return view.updatedAt();
    }
}
