package com.feige.v2.infrastructure.db.commerce;

import static com.feige.v2.infrastructure.db.commerce.CommerceValues.id;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.requireColumn;
import static com.feige.v2.infrastructure.db.commerce.CommerceValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;
import static org.jooq.impl.DSL.val;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.domain.policy.SecondhandPhotoReviewPolicy;
import com.feige.v2.commerce.domain.policy.SecondhandHomeDisplay;
import com.feige.v2.commerce.domain.policy.SecondhandSearchAliases;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.tx.UnitOfWork;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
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
    private static final Field<Integer> SALE_REMINDER_ENABLED =
            field(name("secondhand_global_setting", "sale_reminder_enabled"), Integer.class);
    private static final Field<byte[]> UPDATED_BY = field(name("secondhand_global_setting", "updated_by"), byte[].class);
    private static final Field<java.time.LocalDateTime> CREATED_AT =
            field(name("secondhand_global_setting", "created_at"), java.time.LocalDateTime.class);
    private static final Field<java.time.LocalDateTime> UPDATED_AT =
            field(name("secondhand_global_setting", "updated_at"), java.time.LocalDateTime.class);

    private static final JsonMapper MAPPER = new JsonMapper();

    private final DSLContext dsl;
    private final UnitOfWork unitOfWork;

    public JooqSecondhandGlobalSettingRepository(DSLContext dsl) {
        this(dsl, null);
    }

    public JooqSecondhandGlobalSettingRepository(DSLContext dsl, UnitOfWork unitOfWork) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.unitOfWork = unitOfWork;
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
    public Optional<Saved> findForShare(long tenantId) {
        return dsl.select(COLUMNS).from(SETTINGS).where(TENANT_ID.eq(tenantId))
                .forShare().fetchOptional(this::map);
    }

    static Optional<SecondhandSearchAliases.Rule> activeSearchAlias(DSLContext db, long tenantId, String keyword) {
        String alias = SecondhandSearchAliases.normalizeAlias(keyword);
        if (!SecondhandSearchAliases.validTerm(alias)) return Optional.empty();
        String path = "$.operational.searchAliases.entries." + MAPPER.writeValueAsString(alias);
        var target = field("JSON_EXTRACT({0}, {1})", String.class, SETTINGS_JSON, val(path));
        var enabled = field("JSON_UNQUOTE(JSON_EXTRACT({0}, '$.operational.searchAliases.enabled'))",
                String.class, SETTINGS_JSON);
        var dbNow = field("UTC_TIMESTAMP(6)", LocalDateTime.class);
        var row = db.select(target, dbNow).from(SETTINGS).where(TENANT_ID.eq(tenantId))
                .and(enabled.eq("true")).fetchOne();
        if (row == null || row.value1() == null) return Optional.empty();
        var rule = readSearchAlias(alias, MAPPER.readTree(row.value1()));
        var now = Objects.requireNonNull(row.value2(), "database UTC clock").toInstant(ZoneOffset.UTC);
        return rule.activeAt(now) ? Optional.of(rule) : Optional.empty();
    }

    @Override
    public List<Long> findSaleReminderTenantsAfter(long afterTenantId, int limit) {
        return dsl.select(TENANT_ID).from(SETTINGS)
                .where(SALE_REMINDER_ENABLED.eq(1)).and(TENANT_ID.gt(afterTenantId))
                .orderBy(TENANT_ID.asc()).limit(limit).fetch(TENANT_ID);
    }

    @Override
    public Optional<Saved> save(long tenantId, SecondhandGlobalSettings settings, PublicId updatedBy,
                                Integer expectedVersion, Instant at) {
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(updatedBy, "updatedBy");
        Objects.requireNonNull(at, "at");
        if (unitOfWork != null) {
            return unitOfWork.inTransaction(
                    () -> saveInTransaction(dsl, tenantId, settings, updatedBy, expectedVersion, at));
        }
        return dsl.transactionResult(configuration -> saveInTransaction(
                org.jooq.impl.DSL.using(configuration), tenantId, settings, updatedBy, expectedVersion, at));
    }

    private Optional<Saved> saveInTransaction(DSLContext tx, long tenantId, SecondhandGlobalSettings settings,
                                               PublicId updatedBy, Integer expectedVersion, Instant at) {
        Optional<Saved> current = new JooqSecondhandGlobalSettingRepository(tx).find(tenantId);
        if (expectedVersion == null) {
            if (current.isPresent()) {
                return Optional.empty();
            }
            // 首次初始化：version 从 1 起。唯一键撞车（并发初始化）由调用方按冲突处理。
            try {
                tx.insertInto(SETTINGS)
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
            var saved = new JooqSecondhandGlobalSettingRepository(tx).find(tenantId);
            saved.ifPresent(row -> captureCampaignStarts(tx, tenantId, null, settings, row.version(), at));
            return saved;
        }
        if (current.isEmpty() || current.get().version() != expectedVersion) {
            return Optional.empty();
        }
        int affected = tx.update(SETTINGS)
                .set(SETTINGS_JSON, toJson(settings))
                .set(VERSION, expectedVersion + 1)
                .set(UPDATED_BY, UuidBytes.toBytes(updatedBy.uuid()))
                .set(UPDATED_AT, utc(at))
                .where(TENANT_ID.eq(tenantId))
                .and(VERSION.eq(expectedVersion))
                .execute();
        if (affected == 0) return Optional.empty();
        var saved = new JooqSecondhandGlobalSettingRepository(tx).find(tenantId);
        saved.ifPresent(row -> captureCampaignStarts(tx, tenantId, current.get().settings(), settings, row.version(), at));
        return saved;
    }

    private static void captureCampaignStarts(DSLContext tx, long tenantId, SecondhandGlobalSettings previous,
                                              SecondhandGlobalSettings next, long revision, Instant at) {
        var previousByKey = previous == null ? java.util.Map.<String, SecondhandCampaignSchedule.Campaign>of()
                : previous.campaignSchedule().campaigns().stream().collect(
                        java.util.stream.Collectors.toMap(SecondhandCampaignSchedule.Campaign::key, row -> row));
        var occurrenceTable = table(name("secondhand_campaign_start_outbox"));
        for (var campaign : next.campaignSchedule().campaigns()) {
            if (!campaign.enabled()) continue;
            var old = previousByKey.get(campaign.key());
            boolean startsNewOccurrence = old == null || !old.enabled() || !old.startsAt().equals(campaign.startsAt());
            if (!startsNewOccurrence) continue;
            tx.insertInto(occurrenceTable)
                    .set(field(name("id"), byte[].class), UuidBytes.toBytes(PublicId.random().uuid()))
                    .set(field(name("tenant_id"), Long.class), tenantId)
                    .set(field(name("campaign_key"), String.class), campaign.key())
                    .set(field(name("campaign_title"), String.class), campaign.title())
                    .set(field(name("starts_at"), LocalDateTime.class), utc(campaign.startsAt()))
                    .set(field(name("ends_at"), LocalDateTime.class), utc(campaign.endsAt()))
                    .set(field(name("revision"), Long.class), revision)
                    .set(field(name("state"), String.class), "PENDING")
                    .set(field(name("available_at"), LocalDateTime.class), utc(campaign.startsAt()))
                    .set(field(name("lease_until"), LocalDateTime.class), (LocalDateTime) null)
                    .set(field(name("created_at"), LocalDateTime.class), utc(at))
                    .onDuplicateKeyIgnore()
                    .execute();
        }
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
            retention.put("consultationFollowUpCooldownSeconds", settings.imRetention().consultationFollowUpCooldownSeconds());
            retention.put("consultationFirstContactDailyLimit", settings.imRetention().consultationFirstContactDailyLimit());

            ObjectNode moderation = root.putObject("moderation");
            moderation.put("reviewEnabled", settings.moderation().reviewEnabled());
            moderation.set("photoReview", MAPPER.valueToTree(settings.moderation().photoReview()));
            moderation.set("lowPriceReview", MAPPER.valueToTree(settings.moderation().lowPriceReview()));

            ObjectNode expiry = root.putObject("expiryHandling");
            expiry.put("overQuotaStrategy", settings.expiryHandling().overQuotaStrategy().name());
            expiry.put("keepRecentN", settings.expiryHandling().keepRecentN());

            ObjectNode feePolicy = root.putObject("feePolicy");
            feePolicy.put("buyerServiceFeeBps", settings.feePolicy().buyerServiceFeeBps());
            feePolicy.put("sellerCommissionBps", settings.feePolicy().sellerCommissionBps());
            feePolicy.put("memberServiceFeeDiscountBps", settings.feePolicy().memberServiceFeeDiscountBps());
            feePolicy.put("memberCommissionDiscountBps", settings.feePolicy().memberCommissionDiscountBps());
            ArrayNode channelRules = feePolicy.putArray("channelFeeRules");
            for (SecondhandGlobalSettings.ChannelFeeRule rule : settings.feePolicy().channelFeeRules()) {
                ObjectNode node = channelRules.addObject();
                node.put("channel", rule.channel());
                node.put("enabled", rule.enabled());
                node.put("rateBps", rule.rateBps());
                node.put("fixedCostMinor", rule.fixedCostMinor());
                node.put("feeBasis", rule.feeBasis().name());
                node.put("buyerShareBps", rule.buyerShareBps());
                node.put("sellerShareBps", rule.sellerShareBps());
                node.put("platformShareBps", rule.platformShareBps());
                node.put("minimumPlatformMarginMinor", rule.minimumPlatformMarginMinor());
            }

            ObjectNode operational = root.putObject("operational");
            SecondhandGlobalSettings.OperationalSettings ops = settings.operational();
            operational.put("buyerReservationLimit", ops.buyerReservationLimit());
            operational.put("buyerCancellationCooldownMinutes", ops.buyerCancellationCooldownMinutes());
            operational.put("restockNoticeEnabled", ops.restockNoticeEnabled());
            operational.put("priceDropNoticeEnabled", ops.priceDropNoticeEnabled());
            operational.put("supportResponseHours", ops.supportResponseHours());
            operational.put("supportResolutionHours", ops.supportResolutionHours());
            var quietHours = ops.marketingQuietHours();
            ObjectNode marketingQuietHours = operational.putObject("marketingQuietHours");
            marketingQuietHours.put("enabled", quietHours.enabled());
            marketingQuietHours.put("startsAt", quietHours.startsAt());
            marketingQuietHours.put("endsAt", quietHours.endsAt());
            operational.put("exclusiveOffersEnabled", ops.exclusiveOffersEnabled());
            var home = ops.homeDisplay();
            ObjectNode homeNode = operational.putObject("homeDisplay");
            homeNode.put("featuredCount", home.featuredCount());
            homeNode.put("sellerWindow", home.sellerWindow());
            homeNode.put("sellerCap", home.sellerCap());
            homeNode.put("fillFeatured", home.fillFeatured());
            ObjectNode aliases = operational.putObject("searchAliases");
            aliases.put("enabled", ops.searchAliases().enabled());
            ObjectNode entries = aliases.putObject("entries");
            for (var rule : ops.searchAliases().rules()) {
                ObjectNode entry = entries.putObject(rule.alias());
                entry.put("kind", rule.kind().name());
                entry.put("value", rule.value());
                if (rule.expiresAt() != null) entry.put("expiresAt", rule.expiresAt().toString());
            }
            ObjectNode freeGift = operational.putObject("freeGiftPolicy");
            freeGift.put("enabled", ops.freeGiftPolicy().enabled());
            ArrayNode disabledGiftCategories = freeGift.putArray("disabledCategories");
            ops.freeGiftPolicy().disabledCategories().forEach(disabledGiftCategories::add);
            ObjectNode saleReminder = operational.putObject("saleReminder");
            writeSaleReminderRule(saleReminder, ops.saleReminder().forCategory(null));
            var categories = saleReminder.putArray("categories");
            for (var category : ops.saleReminder().categories()) {
                var entry = categories.addObject();
                entry.put("category", category.category());
                writeSaleReminderRule(entry.putObject("rule"), category.rule());
            }
            ObjectNode sellerCount = operational.putObject("sellerCountPolicy");
            sellerCount.put("includeFullyRefunded", ops.sellerCountPolicy().includeFullyRefunded());
            sellerCount.put("includePartiallyRefunded", ops.sellerCountPolicy().includePartiallyRefunded());
            sellerCount.put("includeFreeGifts", ops.sellerCountPolicy().includeFreeGifts());
            ObjectNode credit = operational.putObject("creditRewards");
            credit.put("completedDelta", ops.creditRewards().completedDelta());
            credit.put("arbitrationLossDelta", ops.creditRewards().arbitrationLossDelta());
            credit.put("ruleVersion", ops.creditRewards().ruleVersion());
            ObjectNode want = operational.putObject("wantControls");
            want.put("enabled", ops.wantControls().enabled());
            want.put("unlimited", ops.wantControls().unlimited());
            want.put("dailyLimit", ops.wantControls().dailyLimit());
            want.put("cooldownSeconds", ops.wantControls().cooldownSeconds());
            ObjectNode sla = operational.putObject("reviewSla");
            sla.put("reviewSlaHours", ops.reviewSla().reviewSlaHours());
            ObjectNode bounds = operational.putObject("publishBounds");
            bounds.put("priceMinAmountMinor", ops.publishBounds().priceMinAmountMinor());
            bounds.put("priceMaxAmountMinor", ops.publishBounds().priceMaxAmountMinor());
            bounds.put("maxMedia", ops.publishBounds().maxMedia());
            bounds.put("maxWeightGrams", ops.publishBounds().maxWeightGrams());
            bounds.put("maxCommentCodePoints", ops.publishBounds().maxCommentCodePoints());
            bounds.put("maxRatingChars", ops.publishBounds().maxRatingChars());
            bounds.put("maxOfferMessageChars", ops.publishBounds().maxOfferMessageChars());

            ObjectNode categoryDisclosure = root.putObject("categoryDisclosureTemplates");
            ArrayNode disclosureCategories = categoryDisclosure.putArray("categories");
            for (SecondhandGlobalSettings.CategoryDisclosureTemplate template
                    : settings.categoryDisclosureTemplates().categories()) {
                ObjectNode category = disclosureCategories.addObject();
                category.put("categoryCode", template.categoryCode());
                category.put("enabled", template.enabled());
                category.put("version", template.version());
                ArrayNode fields = category.putArray("fields");
                for (SecondhandGlobalSettings.DisclosureField disclosureField : template.fields()) {
                    ObjectNode field = fields.addObject();
                    field.put("code", disclosureField.code());
                    field.put("label", disclosureField.label());
                    field.put("type", disclosureField.type().name());
                    field.put("required", disclosureField.required());
                    if (disclosureField.hint() != null) field.put("hint", disclosureField.hint());
                    field.put("maxLength", disclosureField.maxLength());
                    field.put("requiresPhoto", disclosureField.requiresPhoto());
                    ArrayNode options = field.putArray("options");
                    for (SecondhandGlobalSettings.DisclosureOption option : disclosureField.options()) {
                        ObjectNode value = options.addObject();
                        value.put("value", option.value());
                        value.put("label", option.label());
                    }
                }
            }

            ArrayNode campaigns = root.putArray("campaigns");
            for (var campaign : settings.campaignSchedule().campaigns()) {
                ObjectNode node = campaigns.addObject();
                node.put("key", campaign.key());
                node.put("title", campaign.title());
                node.put("position", campaign.position().name());
                node.put("enabled", campaign.enabled());
                node.put("startsAt", campaign.startsAt().toString());
                node.put("endsAt", campaign.endsAt().toString());
                node.put("itemKind", campaign.itemKind().name());
                if (campaign.campusId() != null) node.put("campusId", campaign.campusId().value());
                var subsidy = campaign.subsidy();
                ObjectNode subsidyNode = node.putObject("subsidy");
                subsidyNode.put("enabled", subsidy.enabled());
                subsidyNode.put("totalBudgetMinor", subsidy.totalBudgetMinor());
                subsidyNode.put("discountType", subsidy.discountType().name());
                subsidyNode.put("discountValue", subsidy.discountValue());
                subsidyNode.put("perOrderCapMinor", subsidy.perOrderCapMinor());
                subsidyNode.put("perBuyerCapMinor", subsidy.perBuyerCapMinor());
                ArrayNode campaignCategories = node.putArray("categoryCodes");
                campaign.categoryCodes().forEach(campaignCategories::add);
                ArrayNode items = node.putArray("listingIds");
                campaign.listingIds().forEach(id -> items.add(id.value()));
            }

            var handoff = settings.handoffPolicy();
            ObjectNode handoffNode = root.putObject("handoffPolicy").put("enabled", handoff.enabled())
                    .put("revision", handoff.revision());
            ArrayNode handoffCategories = handoffNode.putArray("categoryCodes");
            handoff.categoryCodes().forEach(handoffCategories::add);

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
                            requiredBasisPoints(feeNode, "memberCommissionDiscountBps"),
                            channelFeeRulesFromJson(feeNode));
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
                            retention.path("destroyEnabled").asBoolean(true),
                            retention.has("consultationFollowUpCooldownSeconds")
                                    ? requiredInt(retention, "consultationFollowUpCooldownSeconds") : 0,
                            retention.has("consultationFirstContactDailyLimit")
                                    ? requiredInt(retention, "consultationFirstContactDailyLimit") : 0),
                    new SecondhandGlobalSettings.Moderation(
                            moderation.path("reviewEnabled").asBoolean(false),
                            photoReviewFrom(moderation.get("photoReview")),
                            lowPriceReviewFrom(moderation.get("lowPriceReview"))),
                    new SecondhandGlobalSettings.ExpiryHandling(
                            SecondhandGlobalSettings.ExpiryHandling.Strategy.valueOf(
                                    expiry.path("overQuotaStrategy").asText("KEEP_ALL")),
                            expiry.path("keepRecentN").asInt(0)),
                    new SecondhandGlobalSettings.NotificationTemplates(overrides),
                    feePolicy, operationalFromJson(root.get("operational")),
                    categoryDisclosureTemplatesFromJson(root.get("categoryDisclosureTemplates")),
                    campaignsFromJson(root.get("campaigns")), handoffFromJson(root.get("handoffPolicy")));
        } catch (V2Exception ex) {
            throw ex;
        } catch (Exception ex) {
            throw ErrorCode.INTERNAL_ERROR.of("二手全局设置载荷损坏，拒绝回退默认值: " + ex.getMessage());
        }
    }

    private static SecondhandGlobalSettings.HandoffPolicy handoffFromJson(JsonNode node) {
        if (node == null) return SecondhandGlobalSettings.HandoffPolicy.disabled();
        JsonNode categories = node.get("categoryCodes");
        if (categories == null || !categories.isArray()) {
            throw ErrorCode.INTERNAL_ERROR.of("面交核验类目须为数组");
        }
        List<String> codes = categories.valueStream().map(category -> {
            if (!category.isString()) throw ErrorCode.INTERNAL_ERROR.of("面交核验类目编码须为字符串");
            return category.asText();
        }).toList();
        return new SecondhandGlobalSettings.HandoffPolicy(requiredBoolean(node, "enabled"), codes,
                requiredLong(node, "revision"));
    }

    private static SecondhandCampaignSchedule campaignsFromJson(JsonNode node) {
        if (node == null) return SecondhandCampaignSchedule.empty();
        if (!node.isArray()) throw ErrorCode.INTERNAL_ERROR.of("专题配置须为数组");
        List<SecondhandCampaignSchedule.Campaign> campaigns = new java.util.ArrayList<>();
        for (JsonNode entry : node) {
            JsonNode subsidyNode = entry.get("subsidy");
            SecondhandCampaignSchedule.Subsidy subsidy = subsidyNode == null
                    ? SecondhandCampaignSchedule.Subsidy.disabled()
                    : new SecondhandCampaignSchedule.Subsidy(requiredBoolean(subsidyNode, "enabled"),
                            requiredLong(subsidyNode, "totalBudgetMinor"),
                            SecondhandCampaignSchedule.DiscountType.valueOf(text(subsidyNode, "discountType")),
                            requiredLong(subsidyNode, "discountValue"),
                            requiredLong(subsidyNode, "perOrderCapMinor"),
                            requiredLong(subsidyNode, "perBuyerCapMinor"));
            campaigns.add(new SecondhandCampaignSchedule.Campaign(
                    text(entry, "key"), text(entry, "title"),
                    SecondhandCampaignSchedule.Position.valueOf(text(entry, "position")),
                    requiredBoolean(entry, "enabled"), Instant.parse(text(entry, "startsAt")),
                    Instant.parse(text(entry, "endsAt")), campaignStrings(entry, "categoryCodes"),
                    SecondhandCampaignSchedule.ItemKind.valueOf(text(entry, "itemKind")),
                    campaignStrings(entry, "listingIds").stream().map(PublicId::parse).toList(), subsidy,
                    entry.hasNonNull("campusId") ? PublicId.parse(text(entry, "campusId")) : null));
        }
        return new SecondhandCampaignSchedule(campaigns);
    }

    private static List<String> campaignStrings(JsonNode node, String field) {
        JsonNode array = node.get(field);
        if (array == null || !array.isArray()) throw ErrorCode.INTERNAL_ERROR.of("专题配置缺少数组 " + field);
        List<String> result = new java.util.ArrayList<>();
        for (JsonNode entry : array) {
            if (!entry.isTextual()) throw ErrorCode.INTERNAL_ERROR.of("专题配置值必须为字符串 " + field);
            result.add(entry.asText());
        }
        return result;
    }

    private static SecondhandGlobalSettings.CategoryDisclosureTemplates categoryDisclosureTemplatesFromJson(
            JsonNode node) {
        if (node == null || node.isNull()) return SecondhandGlobalSettings.CategoryDisclosureTemplates.defaults();
        JsonNode categories = node.get("categories");
        if (categories == null || !categories.isArray()) {
            throw ErrorCode.INTERNAL_ERROR.of("categoryDisclosureTemplates.categories 必须是数组");
        }
        List<SecondhandGlobalSettings.CategoryDisclosureTemplate> templates = new java.util.ArrayList<>();
        for (JsonNode category : categories) {
            List<SecondhandGlobalSettings.DisclosureField> fields = new java.util.ArrayList<>();
            JsonNode fieldNodes = category.get("fields");
            if (fieldNodes == null || !fieldNodes.isArray()) throw ErrorCode.INTERNAL_ERROR.of("披露模板 fields 必须是数组");
            for (JsonNode field : fieldNodes) {
                List<SecondhandGlobalSettings.DisclosureOption> options = new java.util.ArrayList<>();
                JsonNode optionNodes = field.get("options");
                if (optionNodes == null || !optionNodes.isArray()) {
                    throw ErrorCode.INTERNAL_ERROR.of("披露模板 options 必须是数组");
                }
                for (JsonNode option : optionNodes) {
                    options.add(new SecondhandGlobalSettings.DisclosureOption(text(option, "value"),
                            text(option, "label")));
                }
                fields.add(new SecondhandGlobalSettings.DisclosureField(text(field, "code"),
                        text(field, "label"), SecondhandGlobalSettings.DisclosureFieldType.valueOf(
                                text(field, "type")), requiredBoolean(field, "required"),
                        textOrNull(field, "hint"), requiredInt(field, "maxLength"), options,
                        requiredBoolean(field, "requiresPhoto")));
            }
            templates.add(new SecondhandGlobalSettings.CategoryDisclosureTemplate(
                    text(category, "categoryCode"), requiredBoolean(category, "enabled"),
                    requiredInt(category, "version"), fields));
        }
        return new SecondhandGlobalSettings.CategoryDisclosureTemplates(templates);
    }

    private static List<SecondhandGlobalSettings.ChannelFeeRule> channelFeeRulesFromJson(JsonNode feeNode) {
        JsonNode rules = feeNode.get("channelFeeRules");
        if (rules == null || rules.isNull()) return List.of();
        if (!rules.isArray()) throw ErrorCode.INTERNAL_ERROR.of("feePolicy.channelFeeRules must be an array");
        List<SecondhandGlobalSettings.ChannelFeeRule> result = new java.util.ArrayList<>();
        for (JsonNode node : rules) {
            result.add(new SecondhandGlobalSettings.ChannelFeeRule(
                    text(node, "channel"), requiredBoolean(node, "enabled"),
                    requiredBasisPoints(node, "rateBps"), requiredLong(node, "fixedCostMinor"),
                    com.feige.v2.commerce.domain.policy.SecondhandChannelFeeCalculator.FeeBasis.valueOf(
                            text(node, "feeBasis")),
                    requiredBasisPoints(node, "buyerShareBps"),
                    requiredBasisPoints(node, "sellerShareBps"),
                    requiredBasisPoints(node, "platformShareBps"),
                    requiredLong(node, "minimumPlatformMarginMinor")));
        }
        return List.copyOf(result);
    }

    /** 仅允许旧格式整组缺席时迁移默认；组已存在但字段缺失/类型错误一律拒绝。 */
    private static SecondhandGlobalSettings.OperationalSettings operationalFromJson(JsonNode node) {
        if (node == null || node.isNull()) {
            return SecondhandGlobalSettings.OperationalSettings.defaults();
        }
        // node 已经是 operational 节点，传给 requireSection 的必须是组名本身；
        // 之前写的是 "operational.creditRewards" 这类点号全路径，get() 永远取不到，读写往返必炸
        JsonNode credit = requireSection(node, "creditRewards");
        JsonNode want = requireSection(node, "wantControls");
        JsonNode sla = requireSection(node, "reviewSla");
        JsonNode bounds = requireSection(node, "publishBounds");
        JsonNode sellerCount = node.get("sellerCountPolicy");
        JsonNode saleReminder = node.get("saleReminder");
        var reminderPolicy = saleReminder == null ? SecondhandGlobalSettings.SaleReminder.defaults()
                : readSaleReminder(saleReminder);
        var countPolicy = sellerCount == null
                ? SecondhandGlobalSettings.SellerCountPolicy.defaults()
                : new SecondhandGlobalSettings.SellerCountPolicy(
                        requiredBoolean(sellerCount, "includeFullyRefunded"),
                        requiredBoolean(sellerCount, "includePartiallyRefunded"),
                        requiredBoolean(sellerCount, "includeFreeGifts"));
        return new SecondhandGlobalSettings.OperationalSettings(
                new SecondhandGlobalSettings.CreditRewards(requiredInt(credit, "completedDelta"),
                        requiredInt(credit, "arbitrationLossDelta"), requiredInt(credit, "ruleVersion")),
                new SecondhandGlobalSettings.WantControls(requiredBoolean(want, "enabled"),
                        requiredBoolean(want, "unlimited"), optionalInt(want, "dailyLimit"),
                        requiredInt(want, "cooldownSeconds")),
                new SecondhandGlobalSettings.ReviewSla(optionalInt(sla, "reviewSlaHours")),
                new SecondhandGlobalSettings.PublishBounds(requiredLong(bounds, "priceMinAmountMinor"),
                        optionalLong(bounds, "priceMaxAmountMinor"), requiredInt(bounds, "maxMedia"),
                        requiredInt(bounds, "maxWeightGrams"), requiredInt(bounds, "maxCommentCodePoints"),
                        requiredInt(bounds, "maxRatingChars"), requiredInt(bounds, "maxOfferMessageChars")),
                countPolicy, reminderPolicy, readFreeGiftPolicy(node.get("freeGiftPolicy")),
                node.has("buyerReservationLimit") ? requiredInt(node, "buyerReservationLimit") : 0,
                node.has("buyerCancellationCooldownMinutes") ? requiredInt(node, "buyerCancellationCooldownMinutes") : 0,
                !node.has("restockNoticeEnabled") || requiredBoolean(node, "restockNoticeEnabled"),
                node.has("exclusiveOffersEnabled") && requiredBoolean(node, "exclusiveOffersEnabled"),
                readSearchAliases(node.get("searchAliases")), readHomeDisplay(node.get("homeDisplay")),
                !node.has("priceDropNoticeEnabled") || requiredBoolean(node, "priceDropNoticeEnabled"),
                node.has("supportResponseHours") ? requiredInt(node, "supportResponseHours")
                        : SecondhandGlobalSettings.OperationalSettings.DEFAULT_SUPPORT_RESPONSE_HOURS,
                node.has("supportResolutionHours") ? requiredInt(node, "supportResolutionHours")
                        : SecondhandGlobalSettings.OperationalSettings.DEFAULT_SUPPORT_RESOLUTION_HOURS,
                readMarketingQuietHours(node.get("marketingQuietHours")));
    }

    private static com.feige.v2.commerce.domain.policy.SecondhandMarketingQuietHours readMarketingQuietHours(JsonNode node) {
        if (node == null) return com.feige.v2.commerce.domain.policy.SecondhandMarketingQuietHours.defaults();
        return new com.feige.v2.commerce.domain.policy.SecondhandMarketingQuietHours(
                requiredBoolean(node, "enabled"), text(node, "startsAt"), text(node, "endsAt"));
    }

    private static SecondhandHomeDisplay readHomeDisplay(JsonNode node) {
        return node == null ? SecondhandHomeDisplay.defaults() : new SecondhandHomeDisplay(
                requiredInt(node, "featuredCount"), requiredInt(node, "sellerWindow"), requiredInt(node, "sellerCap"),
                requiredBoolean(node, "fillFeatured"));
    }

    private static SecondhandSearchAliases readSearchAliases(JsonNode node) {
        if (node == null) return SecondhandSearchAliases.defaults();
        var entries = requireSection(node, "entries");
        return new SecondhandSearchAliases(requiredBoolean(node, "enabled"), entries.properties().stream()
                .map(entry -> readSearchAlias(entry.getKey(), entry.getValue())).toList());
    }

    private static SecondhandSearchAliases.Rule readSearchAlias(String alias, JsonNode entry) {
        String expiresAt = textOrNull(entry, "expiresAt");
        return new SecondhandSearchAliases.Rule(alias, SecondhandSearchAliases.Kind.valueOf(text(entry, "kind")),
                text(entry, "value"), expiresAt == null ? null : Instant.parse(expiresAt));
    }

    private static SecondhandGlobalSettings.FreeGiftPolicy readFreeGiftPolicy(JsonNode node) {
        if (node == null) return SecondhandGlobalSettings.FreeGiftPolicy.defaults();
        boolean enabled = requiredBoolean(node, "enabled");
        JsonNode categories = node.get("disabledCategories");
        if (categories == null || !categories.isArray()) {
            throw ErrorCode.INTERNAL_ERROR.of("赠送停用类目格式无效");
        }
        var codes = new java.util.ArrayList<String>();
        for (JsonNode category : categories) {
            if (!category.isTextual()) throw ErrorCode.INTERNAL_ERROR.of("赠送停用类目编码无效");
            codes.add(category.asText());
        }
        return new SecondhandGlobalSettings.FreeGiftPolicy(enabled, codes);
    }

    private static void writeSaleReminderRule(ObjectNode node, SecondhandGlobalSettings.SaleReminderRule rule) {
        node.put("enabled", rule.enabled());
        node.put("firstAfterDays", rule.firstAfterDays());
        node.put("repeatEveryDays", rule.repeatEveryDays());
        node.put("maxReminders", rule.maxReminders());
        node.put("graceDays", rule.graceDays());
        node.put("expiryAction", rule.expiryAction().name());
    }

    private static SecondhandGlobalSettings.SaleReminder readSaleReminder(JsonNode node) {
        var school = readSaleReminderRule(node);
        var categories = node.get("categories");
        var overrides = new java.util.ArrayList<SecondhandGlobalSettings.CategorySaleReminder>();
        if (categories != null) {
            if (!categories.isArray()) throw ErrorCode.INTERNAL_ERROR.of("在售提醒类目规则格式无效");
            for (JsonNode row : categories) {
                JsonNode category = row.get("category");
                if (category == null || !category.isTextual()) throw ErrorCode.INTERNAL_ERROR.of("在售提醒类目编码无效");
                overrides.add(new SecondhandGlobalSettings.CategorySaleReminder(category.asText(),
                        readSaleReminderRule(requireSection(row, "rule"))));
            }
        }
        return new SecondhandGlobalSettings.SaleReminder(school.enabled(), school.firstAfterDays(),
                school.repeatEveryDays(), school.maxReminders(), school.graceDays(), school.expiryAction(), overrides);
    }

    private static SecondhandGlobalSettings.SaleReminderRule readSaleReminderRule(JsonNode node) {
        var action = node.get("expiryAction");
        var expiryAction = action == null ? SecondhandGlobalSettings.SaleExpiryAction.REMIND_ONLY
                : SecondhandGlobalSettings.SaleExpiryAction.valueOf(action.asText());
        int grace = node.get("graceDays") == null ? 7 : requiredInt(node, "graceDays");
        return new SecondhandGlobalSettings.SaleReminderRule(requiredBoolean(node, "enabled"),
                requiredInt(node, "firstAfterDays"), requiredInt(node, "repeatEveryDays"),
                requiredInt(node, "maxReminders"), grace, expiryAction);
    }

    private static SecondhandPhotoReviewPolicy photoReviewFrom(JsonNode node) {
        if (node == null) return SecondhandPhotoReviewPolicy.DEFAULT;
        JsonNode overrides = node.get("categoryOverrides");
        if (overrides == null || !overrides.isArray()) {
            throw ErrorCode.INTERNAL_ERROR.of("同图组复核的类目覆盖格式无效");
        }
        var categories = new java.util.ArrayList<SecondhandPhotoReviewPolicy.CategoryOverride>();
        for (JsonNode category : overrides) {
            categories.add(new SecondhandPhotoReviewPolicy.CategoryOverride(text(category, "categoryCode"),
                    photoReviewRuleFrom(category.path("rule"))));
        }
        return new SecondhandPhotoReviewPolicy(photoReviewRuleFrom(node.path("defaults")), categories);
    }

    private static SecondhandPhotoReviewPolicy.Rule photoReviewRuleFrom(JsonNode node) {
        List<String> exclusions = node.has("bundleExclusionPhrases")
                ? campaignStrings(node, "bundleExclusionPhrases") : List.of();
        return new SecondhandPhotoReviewPolicy.Rule(requiredBoolean(node, "enabled"),
                requiredInt(node, "windowHours"), requiredInt(node, "sampleLimit"),
                node.has("minimumMatches") ? requiredInt(node, "minimumMatches") : 1, exclusions);
    }

    private static com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy lowPriceReviewFrom(
            JsonNode node) {
        if (node == null) return com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy.DEFAULT;
        JsonNode overrides = node.get("categoryOverrides");
        if (overrides == null || !overrides.isArray()) {
            throw ErrorCode.INTERNAL_ERROR.of("低价审核的类目覆盖格式无效");
        }
        var categories = new java.util.ArrayList<com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy.CategoryOverride>();
        for (JsonNode category : overrides) {
            categories.add(new com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy.CategoryOverride(
                    text(category, "categoryCode"), lowPriceRuleFrom(category.path("rule"))));
        }
        return new com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy(
                lowPriceRuleFrom(node.path("defaults")), categories);
    }

    private static com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy.Rule lowPriceRuleFrom(
            JsonNode node) {
        JsonNode phrases = node.get("fullSetPhrases");
        if (phrases == null || !phrases.isArray()) {
            throw ErrorCode.INTERNAL_ERROR.of("全套文案线索须为数组");
        }
        List<String> phraseValues = phrases.valueStream().map(value -> {
            if (!value.isTextual()) throw ErrorCode.INTERNAL_ERROR.of("全套文案线索须为字符串");
            return value.asText();
        }).toList();
        return new com.feige.v2.commerce.domain.policy.SecondhandLowPriceReviewPolicy.Rule(
                requiredBoolean(node, "lowPriceEnabled"), requiredLong(node, "thresholdMinor"), phraseValues,
                text(node, "currency"));
    }

    private static int requiredInt(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()) {
            throw ErrorCode.INTERNAL_ERROR.of("二手全局设置缺少整数 operational 字段: " + field);
        }
        return value.intValue();
    }

    private static Integer optionalInt(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) { return null; }
        return requiredInt(node, field);
    }

    private static long requiredLong(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) {
            throw ErrorCode.INTERNAL_ERROR.of("二手全局设置缺少整数 operational 字段: " + field);
        }
        return value.longValue();
    }

    private static Long optionalLong(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) { return null; }
        return requiredLong(node, field);
    }

    private static boolean requiredBoolean(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isBoolean()) {
            throw ErrorCode.INTERNAL_ERROR.of("二手全局设置缺少布尔 operational 字段: " + field);
        }
        return value.booleanValue();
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
