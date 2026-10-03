package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code secondhand_global_setting} 的 jOOQ 仓储：单行/租户、版本化。
 *
 * <p>settings_json 的读写走手工拼装的 JsonNode（与 {@link ArbitrationDocCodec} 同一口径：
 * 不靠 Jackson 反射域记录，域 record 改构造器不会悄悄改变存储格式）。读取失败（JSON 损坏）
 * 直接抛错——设置是权限与收费的解释源，坏载荷绝不能静默退回默认值（fail-closed）。
 */
public final class JooqSecondhandGlobalSettingRepository implements SecondhandGlobalSettingRepository {

    private static final Table<?> SETTINGS = table(name("secondhand_global_setting"));

    private static final Field<byte[]> ID = field(name("secondhand_global_setting", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("secondhand_global_setting", "tenant_id"), Long.class);
    private static final Field<String> SETTINGS_JSON =
            field(name("secondhand_global_setting", "settings_json"), String.class);
    private static final Field<Integer> VERSION = field(name("secondhand_global_setting", "version"), Integer.class);
    private static final Field<byte[]> UPDATED_BY = field(name("secondhand_global_setting", "updated_by"), byte[].class);
    private static final Field<java.time.LocalDateTime> CREATED_AT =
            field(name("secondhand_global_setting", "created_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("secondhand_global_setting", "updated_at"), java.time.LocalDateTime.class);

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final DSLContext dsl;

    public JooqSecondhandGlobalSettingRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<Saved> find(long tenantId) {
        return dsl.select(COLUMNS)
                .from(SETTINGS)
                .where(TENANT_ID.eq(tenantId))
                .limit(1)
                .fetch(this::map)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<Saved> save(long tenantId, SecondhandGlobalSettings settings, PublicId updatedBy,
                                Integer expectedVersion, Instant at) {
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(updatedBy, "updatedBy");
        Objects.requireNonNull(at, "at");
        Optional<Saved> current = find(tenantId);
        if (expectedVersion == null) {
            if (current.isPresent()) {
                return Optional.empty();
            }
            // 首次初始化：version 从 1 起。唯一键撞车（并发初始化）由调用方按冲突处理。
            try {
                dsl.insertInto(SETTINGS)
                        .set(ID, UuidBytes.toBytes(PublicId.random().uuid()))
                        .set(TENANT_ID, tenantId)
                        .set(SETTINGS_JSON, toJson(settings))
                        .set(VERSION, 1)
                        .set(UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid()))
                        .set(CREATED_AT, utc(at))
                        .set(UPDATED_AT, utc(at))
                        .execute();
            } catch (RuntimeException ex) {
                if (!isDuplicateKey(ex)) {
                    throw ex;
                }
                return Optional.empty();
            }
            return find(tenantId);
        }
        if (current.isEmpty() || current.get().version() != expectedVersion) {
            return Optional.empty();
        }
        int affected = dsl.update(SETTINGS)
                .set(SETTINGS_JSON, toJson(settings))
                .set(VERSION, expectedVersion + 1)
                .set(UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid()))
                .set(UPDATED_AT, utc(at))
                .where(TENANT_ID.eq(tenantId))
                .and(VERSION.eq(expectedVersion))
                .execute();
        return affected > 0 ? find(tenantId) : Optional.empty();
    }

    // ------------------------------------------------------------------ 内部

    private static final Field<?>[] COLUMNS = {SETTINGS_JSON, VERSION, UPDATED_BY, UPDATED_AT};

    private Saved map(Record row) {
        long version = requireColumn(row.get(VERSION), "version", "二手全局设置", null);
        SecondhandGlobalSettings settings = fromJson(requireColumn(row.get(SETTINGS_JSON), "settings_json",
                "二手全局设置", version));
        return new Saved(version, settings,
                requireColumn(id(row.get(UPDATED_BY)), "updated_by", "二手全局设置", version),
                CommerceValues.requireInstant(row.get(UPDATED_AT), "updated_at", "二手全局设置", version));
    }

    // ------------------------------------------------------------------ JSON 编解码（手工拼装，格式漂移可审）

    static String toJson(SecondhandGlobalSettings settings) {
        try {
            ObjectNode root = MAPPER.createObjectNode();
            ObjectNode quota = root.putObject("quota");
            quota.put("freeListingQuota", settings.quota().freeListingQuota());
            quota.put("freeUnlimited", settings.quota().freeUnlimited());
            quota.put("membershipTriggerEnabled", settings.quota().membershipTriggerEnabled());

            ObjectNode membership = root.putObject("membership");
            ArrayNode plans = membership.putArray("plans");
            for (SecondhandGlobalSettings.Plan plan : settings.membership().plans()) {
                ObjectNode node = plans.addObject();
                node.put("planCode", plan.planCode().name());
                node.put("enabled", plan.enabled());
                node.put("priceAmountMinor", plan.priceAmountMinor());
                node.put("bonusQuota", plan.bonusQuota());
                node.put("durationDays", plan.durationDays());
            }

            ObjectNode graduation = root.putObject("graduationSeason");
            graduation.put("enabled", settings.graduationSeason().enabled());
            graduation.put("startsAt", settings.graduationSeason().startsAt() == null ? null
                    : settings.graduationSeason().startsAt().toString());
            graduation.put("endsAt", settings.graduationSeason().endsAt() == null ? null
                    : settings.graduationSeason().endsAt().toString());
            graduation.put("quota", settings.graduationSeason().quota());
            graduation.put("unlimited", settings.graduationSeason().unlimited());
            graduation.put("title", settings.graduationSeason().title());
            graduation.put("announcement", settings.graduationSeason().announcement());

            ObjectNode retention = root.putObject("imRetention");
            retention.put("retentionDays", settings.imRetention().retentionDays());
            retention.put("destroyEnabled", settings.imRetention().destroyEnabled());

            ObjectNode moderation = root.putObject("moderation");
            moderation.put("reviewEnabled", settings.moderation().reviewEnabled());

            ObjectNode expiry = root.putObject("expiryHandling");
            expiry.put("overQuotaStrategy", settings.expiryHandling().overQuotaStrategy().name());
            expiry.put("keepRecentN", settings.expiryHandling().keepRecentN());

            ObjectNode feePolicy = root.putObject("feePolicy");
            feePolicy.put("buyerServiceFeeBps", settings.feePolicy().buyerServiceFeeBps());
            feePolicy.put("sellerCommissionBps", settings.feePolicy().sellerCommissionBps());
            feePolicy.put("memberServiceFeeDiscountBps", settings.feePolicy().memberServiceFeeDiscountBps());
            feePolicy.put("memberCommissionDiscountBps", settings.feePolicy().memberCommissionDiscountBps());

            ArrayNode templates = root.putArray("notificationTemplates");
            for (SecondhandGlobalSettings.TemplateOverride override
                    : settings.notificationTemplates().overrides()) {
                ObjectNode node = templates.addObject();
                node.put("templateKey", override.templateKey());
                node.put("title", override.title());
                node.put("body", override.body());
            }
            return MAPPER.writeValueAsString(root);
        } catch (Exception ex) {
            throw ErrorCode.INTERNAL_ERROR.of("二手全局设置序列化失败: " + ex.getMessage());
        }
    }

    static SecondhandGlobalSettings fromJson(String json) {
        try {
            JsonNode root = MAPPER.readTree(json);
            JsonNode quota = requireSection(root, "quota");
            JsonNode membership = requireSection(root, "membership");
            JsonNode graduation = requireSection(root, "graduationSeason");
            JsonNode retention = requireSection(root, "imRetention");
            JsonNode moderation = requireSection(root, "moderation");
            JsonNode expiry = requireSection(root, "expiryHandling");
            JsonNode feeNode = root.get("feePolicy");
            SecondhandGlobalSettings.FeePolicy feePolicy = feeNode == null || feeNode.isNull()
                    ? SecondhandGlobalSettings.FeePolicy.defaults()
                    : new SecondhandGlobalSettings.FeePolicy(
                            requiredBasisPoints(feeNode, "buyerServiceFeeBps"),
                            requiredBasisPoints(feeNode, "sellerCommissionBps"),
                            requiredBasisPoints(feeNode, "memberServiceFeeDiscountBps"),
                            requiredBasisPoints(feeNode, "memberCommissionDiscountBps"));
            JsonNode templates = root.path("notificationTemplates");
            java.util.List<SecondhandGlobalSettings.TemplateOverride> overrides = new java.util.ArrayList<>();
            if (templates.isArray()) {
                for (JsonNode node : templates) {
                    overrides.add(new SecondhandGlobalSettings.TemplateOverride(
                            node.path("templateKey").asText(null),
                            node.path("title").asText(null),
                            node.path("body").asText(null) == null ? null
                                    : node.path("body").asText()));
                }
            }

            List<SecondhandGlobalSettings.Plan> plans = new java.util.ArrayList<>();
            for (JsonNode plan : membership.withArray("plans")) {
                plans.add(new SecondhandGlobalSettings.Plan(
                        SecondhandGlobalSettings.PlanCode.parse(text(plan, "planCode")),
                        plan.path("enabled").asBoolean(false),
                        plan.path("priceAmountMinor").asLong(0),
                        plan.path("bonusQuota").asInt(0),
                        plan.path("durationDays").asInt(0)));
            }
            String startsAt = textOrNull(graduation, "startsAt");
            String endsAt = textOrNull(graduation, "endsAt");
            return new SecondhandGlobalSettings(
                    new SecondhandGlobalSettings.Quota(
                            quota.path("freeListingQuota").asInt(0),
                            quota.path("freeUnlimited").asBoolean(false),
                            quota.path("membershipTriggerEnabled").asBoolean(true)),
                    new SecondhandGlobalSettings.Membership(plans),
                    new SecondhandGlobalSettings.GraduationSeason(
                            graduation.path("enabled").asBoolean(false),
                            startsAt == null ? null : Instant.parse(startsAt),
                            endsAt == null ? null : Instant.parse(endsAt),
                            graduation.path("quota").asInt(0),
                            graduation.path("unlimited").asBoolean(false),
                            text(graduation, "title"),
                            text(graduation, "announcement")),
                    new SecondhandGlobalSettings.ImRetention(
                            retention.path("retentionDays").asInt(90),
                            retention.path("destroyEnabled").asBoolean(true)),
                    new SecondhandGlobalSettings.Moderation(
                            moderation.path("reviewEnabled").asBoolean(false)),
                    new SecondhandGlobalSettings.ExpiryHandling(
                            SecondhandGlobalSettings.ExpiryHandling.Strategy.valueOf(
                                    expiry.path("overQuotaStrategy").asText("KEEP_ALL")),
                            expiry.path("keepRecentN").asInt(0)),
                    new SecondhandGlobalSettings.NotificationTemplates(overrides),
                    feePolicy);
        } catch (V2Exception ex) {
            throw ex;
        } catch (Exception ex) {
            throw ErrorCode.INTERNAL_ERROR.of("二手全局设置载荷损坏，拒绝回退默认值: " + ex.getMessage());
        }
    }

    private static JsonNode requireSection(JsonNode root, String section) {
        JsonNode node = root.get(section);
        if (node == null || !node.isObject()) {
            throw ErrorCode.INTERNAL_ERROR.of("二手全局设置缺少 " + section + " 配置组，拒绝回退默认值");
        }
        return node;
    }

    private static int requiredBasisPoints(JsonNode node, String field) {
        if (!node.isObject()) {
            throw ErrorCode.INTERNAL_ERROR.of("feePolicy must be an object");
        }
        JsonNode value = node.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()) {
            throw ErrorCode.INTERNAL_ERROR.of("feePolicy missing integer field: " + field);
        }
        return value.intValue();
    }

    private static String text(JsonNode node, String field) {
        return node.path(field).asText(null);
    }

    private static String textOrNull(JsonNode node, String field) {
        String raw = text(node, field);
        return raw == null || raw.isBlank() ? null : raw;
    }
}
