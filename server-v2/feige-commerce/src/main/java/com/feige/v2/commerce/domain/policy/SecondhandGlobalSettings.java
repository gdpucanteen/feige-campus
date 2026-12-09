package com.feige.v2.commerce.domain.policy;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;

/**
 * 二手闲置全局设置（后台配置中心，单行/租户、版本化）。
 *
 * <p>执行文档口径：免费在线商品数、会员触发、周期价格、会员福利、毕业季活动、IM 保留期
 * 全部配置驱动，客户端不得写死；"4 件 / 第 5 件触发会员"只是默认配置示例。
 * 额度口径：仅统计有效上架商品（ON_SALE/LOCKED），已售、下架、冻结是否释放额度由配置决定——
 * V2 当前实现：REMOVED/SOLD 一律释放（计数只看 ON_SALE/LOCKED），该口径记录于版本而不是另设开关。
 *
 * <p><b>fail-closed</b>：{@link #defaults()} 是文档登记过的初始口径，只允许在"租户从未配置过"
 * 时作为展示与首次初始化的种子；仓储读取抛错（IO/损坏）必须让调用失败，不得拿默认值继续放行
 * 权限、收费或删除类操作。
 */
public record SecondhandGlobalSettings(Quota quota, Membership membership,
                                       GraduationSeason graduationSeason, ImRetention imRetention,
                                       Moderation moderation, ExpiryHandling expiryHandling,
                                       NotificationTemplates notificationTemplates, FeePolicy feePolicy,
                                       OperationalSettings operational,
                                       CategoryDisclosureTemplates categoryDisclosureTemplates,
                                       SecondhandCampaignSchedule campaignSchedule, HandoffPolicy handoffPolicy) {

    /** 每个租户可配置的会员产品上限（契约 {@code SecondhandMembershipPlan} maxItems 同源）。 */
    private static final int MAX_PLANS = 4;

    public SecondhandGlobalSettings {
        Objects.requireNonNull(quota, "quota");
        Objects.requireNonNull(membership, "membership");
        Objects.requireNonNull(graduationSeason, "graduationSeason");
        Objects.requireNonNull(imRetention, "imRetention");
        Objects.requireNonNull(moderation, "moderation");
        Objects.requireNonNull(expiryHandling, "expiryHandling");
        Objects.requireNonNull(notificationTemplates, "notificationTemplates");
        Objects.requireNonNull(feePolicy, "feePolicy");
        Objects.requireNonNull(operational, "operational");
        Objects.requireNonNull(categoryDisclosureTemplates, "categoryDisclosureTemplates");
        Objects.requireNonNull(campaignSchedule, "campaignSchedule");
        Objects.requireNonNull(handoffPolicy, "handoffPolicy");
        quota.validate();
        membership.validate();
        graduationSeason.validate();
        imRetention.validate();
        moderation.validate();
        expiryHandling.validate();
        notificationTemplates.validate();
        feePolicy.validate();
        operational.validate();
    }

    public SecondhandGlobalSettings(Quota quota, Membership membership, GraduationSeason graduationSeason,
            ImRetention imRetention, Moderation moderation, ExpiryHandling expiryHandling,
            NotificationTemplates notificationTemplates, FeePolicy feePolicy, OperationalSettings operational,
            CategoryDisclosureTemplates categoryDisclosureTemplates, SecondhandCampaignSchedule campaignSchedule) {
        this(quota, membership, graduationSeason, imRetention, moderation, expiryHandling, notificationTemplates,
                feePolicy, operational, categoryDisclosureTemplates, campaignSchedule, HandoffPolicy.disabled());
    }

    /** Backward-compatible constructor for settings rows without campaign placements. */
    public SecondhandGlobalSettings(Quota quota, Membership membership, GraduationSeason graduationSeason,
            ImRetention imRetention, Moderation moderation, ExpiryHandling expiryHandling,
            NotificationTemplates notificationTemplates, FeePolicy feePolicy, OperationalSettings operational,
            CategoryDisclosureTemplates categoryDisclosureTemplates) {
        this(quota, membership, graduationSeason, imRetention, moderation, expiryHandling, notificationTemplates,
                feePolicy, operational, categoryDisclosureTemplates, SecondhandCampaignSchedule.empty());
    }

    /** Backward-compatible full constructor for settings rows that predate category disclosure templates. */
    public SecondhandGlobalSettings(Quota quota, Membership membership, GraduationSeason graduationSeason,
            ImRetention imRetention, Moderation moderation, ExpiryHandling expiryHandling,
            NotificationTemplates notificationTemplates, FeePolicy feePolicy, OperationalSettings operational) {
        this(quota, membership, graduationSeason, imRetention, moderation, expiryHandling, notificationTemplates,
                feePolicy, operational, CategoryDisclosureTemplates.defaults());
    }

    public SecondhandGlobalSettings(
            Quota quota, Membership membership, GraduationSeason graduationSeason,
            ImRetention imRetention, Moderation moderation, ExpiryHandling expiryHandling,
            NotificationTemplates notificationTemplates) {
        this(quota, membership, graduationSeason, imRetention, moderation,
                expiryHandling, notificationTemplates, FeePolicy.defaults());
    }

    /** Backward-compatible constructor for callers without fee or operational configuration. */
    public SecondhandGlobalSettings(
            Quota quota, Membership membership, GraduationSeason graduationSeason,
            ImRetention imRetention, Moderation moderation, ExpiryHandling expiryHandling,
            NotificationTemplates notificationTemplates, FeePolicy feePolicy) {
        this(quota, membership, graduationSeason, imRetention, moderation,
                expiryHandling, notificationTemplates, feePolicy, OperationalSettings.defaults());
    }
    /** 文档登记的初始口径：免费 4 件、超额触发会员、毕业季关闭、IM 默认保留 90 天（可改）。 */
    public static SecondhandGlobalSettings defaults() {
        return new SecondhandGlobalSettings(
                new Quota(4, false, true),
                new Membership(List.of(
                        new Plan(PlanCode.MONTHLY, true, 800, 10, 30),
                        new Plan(PlanCode.QUARTERLY, true, 2000, 30, 90),
                        new Plan(PlanCode.SEMESTER, true, 3000, 50, 150),
                        new Plan(PlanCode.YEARLY, true, 6800, 120, 365))),
                new GraduationSeason(false, null, null, 20, false,
                        "毕业季清仓", "毕业季活动进行中，闲置好物快快上架"),
                new ImRetention(90, true),
                new Moderation(false),
                new ExpiryHandling(ExpiryHandling.Strategy.KEEP_ALL, 0),
                new NotificationTemplates(List.of()),
                FeePolicy.defaults(), OperationalSettings.defaults(), CategoryDisclosureTemplates.defaults());
    }

    /**
     * 有效免费额度解析（单一事实源）：毕业季窗口内用活动额度与活动"免费不限制"口径，
     * 窗口外回落普通配置。发布闸（{@link PublishDecision}）、到期下架守卫
     * （{@code SecondhandQuotaGuardApplicationService}）与到期预览
     * （{@code SecondhandPolicyApplicationService#expiryPreview}）必须共用本方法——
     * 三处曾各算一遍，其中两处漏读 {@code unlimited} 导致"承诺不限制却被下架/被虚报下架"。
     *
     * <p>{@code unlimited=true} 时 {@code freeQuota} 仍如实统计（供展示），但不构成额度天花板。
     */
    public EffectiveQuota effectiveQuotaAt(Instant now) {
        Objects.requireNonNull(now, "now");
        boolean graduationActive = graduationSeason.activeAt(now);
        int freeQuota = graduationActive ? graduationSeason.quota() : quota.freeListingQuota();
        boolean unlimited = graduationActive ? graduationSeason.unlimited() : quota.unlimited();
        return new EffectiveQuota(freeQuota, unlimited, graduationActive);
    }

    /** 有效免费额度三要素；{@code unlimited=true} 表示免费在线数不受限（发布闸放行、下架守卫跳过）。 */
    public record EffectiveQuota(int freeQuota, boolean unlimited, boolean graduationActive) {
    }

    /** Configurable secondhand transaction fees in basis points (10000 = 100%). */
    public record FeePolicy(
            int buyerServiceFeeBps,
            int sellerCommissionBps,
            int memberServiceFeeDiscountBps,
            int memberCommissionDiscountBps,
            List<ChannelFeeRule> channelFeeRules) {

        public static final int BASIS_POINTS_MAX = 10_000;

        public FeePolicy {
            validateBasisPoints("buyerServiceFeeBps", buyerServiceFeeBps);
            validateBasisPoints("sellerCommissionBps", sellerCommissionBps);
            validateBasisPoints("memberServiceFeeDiscountBps", memberServiceFeeDiscountBps);
            validateBasisPoints("memberCommissionDiscountBps", memberCommissionDiscountBps);
            channelFeeRules = channelFeeRules == null ? List.of() : List.copyOf(channelFeeRules);
            Invariant.check(channelFeeRules.size() <= 8, ErrorCode.VALIDATION_FAILED,
                    "支付渠道费率规则最多 8 条");
            long distinctChannels = channelFeeRules.stream().map(ChannelFeeRule::channel).distinct().count();
            Invariant.check(distinctChannels == channelFeeRules.size(), ErrorCode.VALIDATION_FAILED,
                    "支付渠道不得重复配置二手渠道费率");
        }

        public FeePolicy(int buyerServiceFeeBps, int sellerCommissionBps,
                         int memberServiceFeeDiscountBps, int memberCommissionDiscountBps) {
            this(buyerServiceFeeBps, sellerCommissionBps, memberServiceFeeDiscountBps,
                    memberCommissionDiscountBps, List.of());
        }

        public static FeePolicy defaults() {
            return new FeePolicy(0, 0, 0, 0, List.of());
        }

        public void validate() {
            validateBasisPoints("buyerServiceFeeBps", buyerServiceFeeBps);
            validateBasisPoints("sellerCommissionBps", sellerCommissionBps);
            validateBasisPoints("memberServiceFeeDiscountBps", memberServiceFeeDiscountBps);
            validateBasisPoints("memberCommissionDiscountBps", memberCommissionDiscountBps);
            new FeePolicy(buyerServiceFeeBps, sellerCommissionBps,
                    memberServiceFeeDiscountBps, memberCommissionDiscountBps, channelFeeRules);
        }

        private static void validateBasisPoints(String name, int value) {
            Invariant.check(value >= 0 && value <= BASIS_POINTS_MAX, ErrorCode.VALIDATION_FAILED,
                    name + " must be between 0 and " + BASIS_POINTS_MAX + " basis points: " + value);
        }
    }

    /** 按学校配置的渠道合同成本；disabled 与空配置均 fail-closed，不产生渠道扣费。 */
    public record ChannelFeeRule(String channel, boolean enabled, int rateBps, long fixedCostMinor,
                                 SecondhandChannelFeeCalculator.FeeBasis feeBasis,
                                 int buyerShareBps, int sellerShareBps, int platformShareBps,
                                 long minimumPlatformMarginMinor) {
        private static final java.util.Set<String> SUPPORTED_CHANNELS = java.util.Set.of("WECHAT", "TIANQUE");

        public ChannelFeeRule {
            Invariant.check(channel != null && SUPPORTED_CHANNELS.contains(channel), ErrorCode.VALIDATION_FAILED,
                    "二手渠道费率仅支持 WECHAT 或 TIANQUE");
            Invariant.check(rateBps >= 0 && rateBps <= FeePolicy.BASIS_POINTS_MAX,
                    ErrorCode.VALIDATION_FAILED, "渠道费率必须在 0~10000 基点");
            Invariant.check(fixedCostMinor >= 0, ErrorCode.VALIDATION_FAILED, "渠道固定费用不能为负");
            Objects.requireNonNull(feeBasis, "feeBasis");
            Invariant.check(buyerShareBps >= 0 && sellerShareBps >= 0 && platformShareBps >= 0
                            && (long) buyerShareBps + sellerShareBps + platformShareBps == FeePolicy.BASIS_POINTS_MAX,
                    ErrorCode.VALIDATION_FAILED, "渠道费分摊比例之和必须为 10000 基点");
            Invariant.check(minimumPlatformMarginMinor >= 0, ErrorCode.VALIDATION_FAILED,
                    "平台毛利底线不能为负");
        }

        public SecondhandChannelFeeCalculator.Contract contract() {
            return new SecondhandChannelFeeCalculator.Contract(rateBps,
                    com.feige.v2.kernel.money.Money.ofCnyMinor(fixedCostMinor), feeBasis,
                    new SecondhandChannelFeeCalculator.Split(buyerShareBps, sellerShareBps, platformShareBps),
                    com.feige.v2.kernel.money.Money.ofCnyMinor(minimumPlatformMarginMinor));
        }
    }
    /** 运营策略组：默认值精确复刻改造前的信用、想要、审核与发布/文本边界。 */
    public record OperationalSettings(CreditRewards creditRewards, WantControls wantControls,
                                      ReviewSla reviewSla, PublishBounds publishBounds,
                                      SellerCountPolicy sellerCountPolicy, SaleReminder saleReminder,
                                      FreeGiftPolicy freeGiftPolicy, int buyerReservationLimit,
                                      int buyerCancellationCooldownMinutes, boolean restockNoticeEnabled,
                                      boolean exclusiveOffersEnabled, SecondhandSearchAliases searchAliases,
                                      SecondhandHomeDisplay homeDisplay, boolean priceDropNoticeEnabled,
                                      int supportResponseHours, int supportResolutionHours,
                                      SecondhandMarketingQuietHours marketingQuietHours) {
        public static final int DEFAULT_SUPPORT_RESPONSE_HOURS = 24;
        public static final int MAX_SUPPORT_RESPONSE_HOURS = 720;
        public static final int DEFAULT_SUPPORT_RESOLUTION_HOURS = 168;
        public static final int MAX_SUPPORT_RESOLUTION_HOURS = 1440;

        public OperationalSettings {
            Objects.requireNonNull(creditRewards, "creditRewards");
            Objects.requireNonNull(wantControls, "wantControls");
            Objects.requireNonNull(reviewSla, "reviewSla");
            Objects.requireNonNull(publishBounds, "publishBounds");
            Objects.requireNonNull(sellerCountPolicy, "sellerCountPolicy");
            Objects.requireNonNull(saleReminder, "saleReminder");
            Objects.requireNonNull(freeGiftPolicy, "freeGiftPolicy");
            Objects.requireNonNull(searchAliases, "searchAliases");
            Objects.requireNonNull(homeDisplay, "homeDisplay");
            Objects.requireNonNull(marketingQuietHours, "marketingQuietHours");
            Invariant.check(buyerReservationLimit >= 0 && buyerReservationLimit <= 1000,
                    ErrorCode.VALIDATION_FAILED, "买家同时占用上限须为 0～1000 件");
            Invariant.check(buyerCancellationCooldownMinutes >= 0 && buyerCancellationCooldownMinutes <= 1440,
                    ErrorCode.VALIDATION_FAILED, "买家取消后重新占用的间隔须为 0～1440 分钟");
            Invariant.check(supportResponseHours >= 1 && supportResponseHours <= MAX_SUPPORT_RESPONSE_HOURS,
                    ErrorCode.VALIDATION_FAILED, "二手客服首次响应时限须为 1～720 小时");
            Invariant.check(supportResolutionHours >= 1 && supportResolutionHours <= MAX_SUPPORT_RESOLUTION_HOURS,
                    ErrorCode.VALIDATION_FAILED, "二手客服结案时限须为 1～1440 小时");
            creditRewards.validate();
            wantControls.validate();
            reviewSla.validate();
            publishBounds.validate();
        }

        public OperationalSettings(CreditRewards creditRewards, WantControls wantControls,
                                   ReviewSla reviewSla, PublishBounds publishBounds,
                                   SellerCountPolicy sellerCountPolicy, SaleReminder saleReminder,
                                   FreeGiftPolicy freeGiftPolicy, int buyerReservationLimit,
                                   int buyerCancellationCooldownMinutes, boolean restockNoticeEnabled,
                                   boolean exclusiveOffersEnabled, SecondhandSearchAliases searchAliases,
                                   SecondhandHomeDisplay homeDisplay, boolean priceDropNoticeEnabled,
                                   int supportResponseHours, int supportResolutionHours) {
            this(creditRewards, wantControls, reviewSla, publishBounds, sellerCountPolicy, saleReminder,
                    freeGiftPolicy, buyerReservationLimit, buyerCancellationCooldownMinutes, restockNoticeEnabled,
                    exclusiveOffersEnabled, searchAliases, homeDisplay, priceDropNoticeEnabled,
                    supportResponseHours, supportResolutionHours, SecondhandMarketingQuietHours.defaults());
        }

        public OperationalSettings(CreditRewards creditRewards, WantControls wantControls,
                                   ReviewSla reviewSla, PublishBounds publishBounds,
                                   SellerCountPolicy sellerCountPolicy, SaleReminder saleReminder,
                                   FreeGiftPolicy freeGiftPolicy, int buyerReservationLimit,
                                   int buyerCancellationCooldownMinutes, boolean restockNoticeEnabled,
                                   boolean exclusiveOffersEnabled, SecondhandSearchAliases searchAliases,
                                   SecondhandHomeDisplay homeDisplay, boolean priceDropNoticeEnabled) {
            this(creditRewards, wantControls, reviewSla, publishBounds, sellerCountPolicy, saleReminder,
                    freeGiftPolicy, buyerReservationLimit, buyerCancellationCooldownMinutes, restockNoticeEnabled,
                    exclusiveOffersEnabled, searchAliases, homeDisplay, priceDropNoticeEnabled,
                    DEFAULT_SUPPORT_RESPONSE_HOURS, DEFAULT_SUPPORT_RESOLUTION_HOURS);
        }

        public OperationalSettings(CreditRewards creditRewards, WantControls wantControls,
                                   ReviewSla reviewSla, PublishBounds publishBounds,
                                   SellerCountPolicy sellerCountPolicy, SaleReminder saleReminder,
                                   FreeGiftPolicy freeGiftPolicy, int buyerReservationLimit,
                                   int buyerCancellationCooldownMinutes, boolean restockNoticeEnabled,
                                   boolean exclusiveOffersEnabled, SecondhandSearchAliases searchAliases,
                                   SecondhandHomeDisplay homeDisplay) {
            this(creditRewards, wantControls, reviewSla, publishBounds, sellerCountPolicy, saleReminder,
                    freeGiftPolicy, buyerReservationLimit, buyerCancellationCooldownMinutes, restockNoticeEnabled,
                    exclusiveOffersEnabled, searchAliases, homeDisplay, true);
        }

        public OperationalSettings(CreditRewards creditRewards, WantControls wantControls,
                                   ReviewSla reviewSla, PublishBounds publishBounds,
                                   SellerCountPolicy sellerCountPolicy, SaleReminder saleReminder,
                                   FreeGiftPolicy freeGiftPolicy, int buyerReservationLimit,
                                   int buyerCancellationCooldownMinutes, boolean restockNoticeEnabled,
                                   boolean exclusiveOffersEnabled, SecondhandSearchAliases searchAliases) {
            this(creditRewards, wantControls, reviewSla, publishBounds, sellerCountPolicy, saleReminder,
                    freeGiftPolicy, buyerReservationLimit, buyerCancellationCooldownMinutes, restockNoticeEnabled,
                    exclusiveOffersEnabled, searchAliases, SecondhandHomeDisplay.defaults());
        }

        public OperationalSettings(CreditRewards creditRewards, WantControls wantControls,
                                   ReviewSla reviewSla, PublishBounds publishBounds,
                                   SellerCountPolicy sellerCountPolicy, SaleReminder saleReminder,
                                   FreeGiftPolicy freeGiftPolicy, int buyerReservationLimit,
                                   int buyerCancellationCooldownMinutes, boolean restockNoticeEnabled,
                                   boolean exclusiveOffersEnabled) {
            this(creditRewards, wantControls, reviewSla, publishBounds, sellerCountPolicy, saleReminder,
                    freeGiftPolicy, buyerReservationLimit, buyerCancellationCooldownMinutes, restockNoticeEnabled,
                    exclusiveOffersEnabled, SecondhandSearchAliases.defaults());
        }

        public OperationalSettings(CreditRewards creditRewards, WantControls wantControls,
                                   ReviewSla reviewSla, PublishBounds publishBounds,
                                   SellerCountPolicy sellerCountPolicy, SaleReminder saleReminder,
                                   FreeGiftPolicy freeGiftPolicy, int buyerReservationLimit,
                                   int buyerCancellationCooldownMinutes, boolean restockNoticeEnabled) {
            this(creditRewards, wantControls, reviewSla, publishBounds, sellerCountPolicy, saleReminder,
                    freeGiftPolicy, buyerReservationLimit, buyerCancellationCooldownMinutes, restockNoticeEnabled, false);
        }

        public OperationalSettings(CreditRewards creditRewards, WantControls wantControls,
                                   ReviewSla reviewSla, PublishBounds publishBounds,
                                   SellerCountPolicy sellerCountPolicy, SaleReminder saleReminder,
                                   FreeGiftPolicy freeGiftPolicy, int buyerReservationLimit,
                                   int buyerCancellationCooldownMinutes) {
            this(creditRewards, wantControls, reviewSla, publishBounds, sellerCountPolicy, saleReminder,
                    freeGiftPolicy, buyerReservationLimit, buyerCancellationCooldownMinutes, true);
        }

        public OperationalSettings(CreditRewards creditRewards, WantControls wantControls,
                                   ReviewSla reviewSla, PublishBounds publishBounds,
                                   SellerCountPolicy sellerCountPolicy, SaleReminder saleReminder,
                                   FreeGiftPolicy freeGiftPolicy, int buyerReservationLimit) {
            this(creditRewards, wantControls, reviewSla, publishBounds, sellerCountPolicy, saleReminder,
                    freeGiftPolicy, buyerReservationLimit, 0);
        }

        public OperationalSettings(CreditRewards creditRewards, WantControls wantControls,
                                   ReviewSla reviewSla, PublishBounds publishBounds,
                                   SellerCountPolicy sellerCountPolicy, SaleReminder saleReminder,
                                   FreeGiftPolicy freeGiftPolicy) {
            this(creditRewards, wantControls, reviewSla, publishBounds, sellerCountPolicy, saleReminder,
                    freeGiftPolicy, 0);
        }

        public OperationalSettings(CreditRewards creditRewards, WantControls wantControls,
                                   ReviewSla reviewSla, PublishBounds publishBounds,
                                   SellerCountPolicy sellerCountPolicy, SaleReminder saleReminder) {
            this(creditRewards, wantControls, reviewSla, publishBounds, sellerCountPolicy, saleReminder,
                    FreeGiftPolicy.defaults());
        }

        public OperationalSettings(CreditRewards creditRewards, WantControls wantControls,
                                   ReviewSla reviewSla, PublishBounds publishBounds, SellerCountPolicy sellerCountPolicy) {
            this(creditRewards, wantControls, reviewSla, publishBounds, sellerCountPolicy, SaleReminder.defaults());
        }

        public OperationalSettings(CreditRewards creditRewards, WantControls wantControls,
                                   ReviewSla reviewSla, PublishBounds publishBounds) {
            this(creditRewards, wantControls, reviewSla, publishBounds, SellerCountPolicy.defaults());
        }

        public static OperationalSettings defaults() {
            return new OperationalSettings(CreditRewards.defaults(), WantControls.defaults(),
                    ReviewSla.defaults(), PublishBounds.defaults());
        }

        public void validate() { }
    }

    /** School-scoped, versioned disclosure templates keyed by the existing category code. */
    public record CategoryDisclosureTemplates(List<CategoryDisclosureTemplate> categories) {
        public static final int MAX_CATEGORIES = 50;
        public static final int MAX_FIELDS_PER_CATEGORY = 20;
        public static final int MAX_OPTIONS_PER_FIELD = 20;

        public CategoryDisclosureTemplates {
            categories = categories == null ? List.of() : List.copyOf(categories);
            Invariant.check(categories.size() <= MAX_CATEGORIES, ErrorCode.VALIDATION_FAILED,
                    "品类披露模板最多配置 " + MAX_CATEGORIES + " 个类目");
            Invariant.check(categories.stream().map(CategoryDisclosureTemplate::categoryCode).distinct().count()
                            == categories.size(),
                    ErrorCode.VALIDATION_FAILED, "品类披露模板的类目编码不得重复");
        }

        public static CategoryDisclosureTemplates defaults() {
            return new CategoryDisclosureTemplates(List.of());
        }

        public CategoryDisclosureTemplate forCategory(String categoryCode) {
            if (categoryCode == null) return null;
            return categories.stream().filter(template -> template.categoryCode().equals(categoryCode))
                    .findFirst().orElse(null);
        }
    }

    public record CategoryDisclosureTemplate(String categoryCode, boolean enabled, int version,
                                             List<DisclosureField> fields) {
        public CategoryDisclosureTemplate {
            Objects.requireNonNull(categoryCode, "categoryCode");
            fields = fields == null ? List.of() : List.copyOf(fields);
            Invariant.check(categoryCode.matches("[A-Z][A-Z0-9_]{0,31}"), ErrorCode.VALIDATION_FAILED,
                    "品类披露模板类目编码无效: " + categoryCode);
            Invariant.check(version >= 1, ErrorCode.VALIDATION_FAILED, "品类披露模板版本须从 1 起");
            Invariant.check(fields.size() <= CategoryDisclosureTemplates.MAX_FIELDS_PER_CATEGORY,
                    ErrorCode.VALIDATION_FAILED, "单个类目的披露字段最多 20 项");
            Invariant.check(fields.stream().map(DisclosureField::code).distinct().count() == fields.size(),
                    ErrorCode.VALIDATION_FAILED, "同一模板内字段编码不得重复");
            Invariant.check(!enabled || !fields.isEmpty(), ErrorCode.VALIDATION_FAILED,
                    "启用品类披露模板时至少配置一个字段");
        }
    }

    public enum DisclosureFieldType {
        TEXT, TEXTAREA, NUMBER, SINGLE_SELECT, BOOLEAN
    }

    public record DisclosureField(String code, String label, DisclosureFieldType type, boolean required,
                                  String hint, int maxLength, List<DisclosureOption> options,
                                  boolean requiresPhoto) {
        public DisclosureField {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(type, "type");
            options = options == null ? List.of() : List.copyOf(options);
            Invariant.check(code.matches("[A-Z][A-Z0-9_]{0,31}"), ErrorCode.VALIDATION_FAILED,
                    "披露字段编码无效: " + code);
            Invariant.check(!label.isBlank() && label.length() <= 32, ErrorCode.VALIDATION_FAILED,
                    "披露字段名称须为 1～32 字符");
            Invariant.check(hint == null || hint.length() <= 160, ErrorCode.VALIDATION_FAILED,
                    "披露字段提示语最多 160 字符");
            Invariant.check(maxLength >= 0 && maxLength <= 500, ErrorCode.VALIDATION_FAILED,
                    "披露字段最大长度须为 0～500 字符");
            Invariant.check(options.size() <= CategoryDisclosureTemplates.MAX_OPTIONS_PER_FIELD,
                    ErrorCode.VALIDATION_FAILED, "单个披露字段最多配置 20 个选项");
            Invariant.check(options.stream().map(DisclosureOption::value).distinct().count() == options.size(),
                    ErrorCode.VALIDATION_FAILED, "披露字段选项值不得重复");
            if (type == DisclosureFieldType.SINGLE_SELECT) {
                Invariant.check(!options.isEmpty(), ErrorCode.VALIDATION_FAILED, "单选字段必须配置选项");
            } else {
                Invariant.check(options.isEmpty(), ErrorCode.VALIDATION_FAILED, "只有单选字段可以配置选项");
            }
        }
    }

    public record DisclosureOption(String value, String label) {
        public DisclosureOption {
            Objects.requireNonNull(value, "value");
            Objects.requireNonNull(label, "label");
            Invariant.check(value.matches("[A-Z][A-Z0-9_]{0,31}"), ErrorCode.VALIDATION_FAILED,
                    "披露字段选项编码无效: " + value);
            Invariant.check(!label.isBlank() && label.length() <= 32, ErrorCode.VALIDATION_FAILED,
                    "披露字段选项名称须为 1～32 字符");
        }
    }

    public record FreeGiftPolicy(boolean enabled, List<String> disabledCategories) {
        public FreeGiftPolicy {
            Invariant.check(disabledCategories != null && disabledCategories.size() <= 50
                            && disabledCategories.stream().allMatch(code -> code != null && code.matches("[A-Z][A-Z0-9_]{0,31}"))
                            && disabledCategories.stream().distinct().count() == disabledCategories.size(),
                    ErrorCode.VALIDATION_FAILED, "赠送停用类目最多 50 个，编码须有效且不重复");
            disabledCategories = List.copyOf(disabledCategories);
        }

        public static FreeGiftPolicy defaults() {
            return new FreeGiftPolicy(true, List.of());
        }

        public void requireAllowed(String category) {
            Invariant.check(enabled, ErrorCode.ACCESS_DENIED, "本校已暂停免费赠送");
            Invariant.check(category == null || !disabledCategories.contains(category.strip()),
                    ErrorCode.ACCESS_DENIED, "该类目已暂停免费赠送");
        }
    }

    public record HandoffPolicy(boolean enabled, List<String> categoryCodes, long revision) {
        public HandoffPolicy {
            if (categoryCodes == null || categoryCodes.size() > 50
                    || !categoryCodes.stream().allMatch(code -> code != null && code.matches("[A-Z][A-Z0-9_]{0,31}"))
                    || categoryCodes.stream().distinct().count() != categoryCodes.size()) {
                throw ErrorCode.VALIDATION_FAILED.of("面交核验最多可选择 50 个类目，编码须有效且不重复");
            }
            Invariant.check(revision >= 0 && (!enabled || revision > 0), ErrorCode.VALIDATION_FAILED,
                    "面交核验政策版本无效");
            categoryCodes = List.copyOf(categoryCodes.stream().sorted().toList());
        }

        public static HandoffPolicy disabled() {
            return new HandoffPolicy(false, List.of(), 0);
        }

        public boolean allows(String categoryCode) {
            return enabled && (categoryCodes.isEmpty() || categoryCode != null && categoryCodes.contains(categoryCode));
        }
    }

    public record SaleReminder(boolean enabled, int firstAfterDays, int repeatEveryDays, int maxReminders,
                               int graceDays, SaleExpiryAction expiryAction, List<CategorySaleReminder> categories) {
        public SaleReminder {
            new SaleReminderRule(enabled, firstAfterDays, repeatEveryDays, maxReminders, graceDays, expiryAction);
            categories = List.copyOf(categories);
            Invariant.check(categories.size() <= 50 && categories.stream().map(CategorySaleReminder::category)
                    .distinct().count() == categories.size(), ErrorCode.VALIDATION_FAILED,
                    "在售提醒最多配置 50 个类目且类目不可重复");
        }

        public SaleReminder(boolean enabled, int firstAfterDays, int repeatEveryDays, int maxReminders) {
            this(enabled, firstAfterDays, repeatEveryDays, maxReminders, 7, SaleExpiryAction.REMIND_ONLY, List.of());
        }

        public static SaleReminder defaults() {
            return new SaleReminder(false, 30, 7, 3);
        }

        public int earliestFirstReminderDays() {
            return categories.stream().map(CategorySaleReminder::rule).filter(SaleReminderRule::enabled)
                    .mapToInt(SaleReminderRule::firstAfterDays).reduce(firstAfterDays, Math::min);
        }

        public SaleReminderRule forCategory(String category) {
            return categories.stream().filter(row -> row.category().equals(category)).findFirst()
                    .map(CategorySaleReminder::rule).orElseGet(() -> new SaleReminderRule(enabled,
                            firstAfterDays, repeatEveryDays, maxReminders, graceDays, expiryAction));
        }
    }

    public enum SaleExpiryAction { REMIND_ONLY, HIDE }

    public record CategorySaleReminder(String category, SaleReminderRule rule) {
        public CategorySaleReminder {
            Invariant.check(category != null && category.matches("[A-Z][A-Z0-9_]{0,31}"),
                    ErrorCode.VALIDATION_FAILED, "在售提醒类目编码无效");
            Objects.requireNonNull(rule, "rule");
        }
    }

    public record SaleReminderRule(boolean enabled, int firstAfterDays, int repeatEveryDays, int maxReminders,
                                   int graceDays, SaleExpiryAction expiryAction) {
        public SaleReminderRule {
            Invariant.check(firstAfterDays >= 1 && firstAfterDays <= 90, ErrorCode.VALIDATION_FAILED,
                    "首次在售提醒须为 1～90 天");
            Invariant.check(repeatEveryDays >= 1 && repeatEveryDays <= 30, ErrorCode.VALIDATION_FAILED,
                    "在售提醒间隔须为 1～30 天");
            Invariant.check(maxReminders >= 1 && maxReminders <= 10, ErrorCode.VALIDATION_FAILED,
                    "每轮在售提醒次数须为 1～10 次");
            Invariant.check(graceDays >= 1 && graceDays <= 30, ErrorCode.VALIDATION_FAILED,
                    "在售宽限期须为 1～30 天");
            Objects.requireNonNull(expiryAction, "expiryAction");
        }
    }

    /** 公开卖家成交次数的学校级统计口径；改动后历史订单按新口径重新聚合。 */
    public record SellerCountPolicy(boolean includeFullyRefunded, boolean includePartiallyRefunded,
                                    boolean includeFreeGifts) {
        public static SellerCountPolicy defaults() {
            return new SellerCountPolicy(false, true, true);
        }
    }

    public record CreditRewards(int completedDelta, int arbitrationLossDelta, int ruleVersion) {
        public CreditRewards {
            Invariant.check(completedDelta >= 0 && completedDelta <= 1000,
                    ErrorCode.VALIDATION_FAILED, "完成奖励必须在 0~1000");
            Invariant.check(arbitrationLossDelta >= -1000 && arbitrationLossDelta <= 0,
                    ErrorCode.VALIDATION_FAILED, "仲裁败诉扣分必须在 -1000~0");
            Invariant.check(ruleVersion >= 1 && ruleVersion <= 9999,
                    ErrorCode.VALIDATION_FAILED, "信用规则版本必须在 1~9999");
        }
        public static CreditRewards defaults() { return new CreditRewards(2, -10, 1); }
        public void validate() { }
    }

    public record WantControls(boolean enabled, boolean unlimited, Integer dailyLimit, int cooldownSeconds) {
        public WantControls {
            Invariant.check(cooldownSeconds >= 0 && cooldownSeconds <= 86400,
                    ErrorCode.VALIDATION_FAILED, "想要冷却必须在 0~86400 秒");
            if (!unlimited) {
                Invariant.check(dailyLimit != null && dailyLimit >= 1 && dailyLimit <= 1000,
                        ErrorCode.VALIDATION_FAILED, "限制想要频次时必须配置 1~1000 的每日上限");
            }
        }
        public static WantControls defaults() { return new WantControls(true, true, null, 0); }
        public void validate() { }
    }

    /** null=不设 SLA；仅用于管理队列超时告警，不触发自动通过或拒绝。 */
    public record ReviewSla(Integer reviewSlaHours) {
        public ReviewSla {
            Invariant.check(reviewSlaHours == null || (reviewSlaHours >= 1 && reviewSlaHours <= 720),
                    ErrorCode.VALIDATION_FAILED, "审核 SLA 必须在 1~720 小时，或为空");
        }
        public static ReviewSla defaults() { return new ReviewSla(null); }
        public void validate() { }
    }

    /** 动态边界只允许收紧既有物理硬上限；null 价格上限保持当前无上限行为。 */
    public record PublishBounds(long priceMinAmountMinor, Long priceMaxAmountMinor,
                                int maxMedia, int maxWeightGrams, int maxCommentCodePoints,
                                int maxRatingChars, int maxOfferMessageChars) {
        public PublishBounds {
            Invariant.check(priceMinAmountMinor >= 0, ErrorCode.VALIDATION_FAILED, "价格下限不得为负");
            Invariant.check(priceMaxAmountMinor == null || priceMaxAmountMinor >= priceMinAmountMinor,
                    ErrorCode.VALIDATION_FAILED, "价格上限不得低于价格下限");
            Invariant.check(maxMedia >= 1 && maxMedia <= 9,
                    ErrorCode.VALIDATION_FAILED, "图片上限必须在 1~9");
            Invariant.check(maxWeightGrams >= 1 && maxWeightGrams <= 1_000_000,
                    ErrorCode.VALIDATION_FAILED, "重量上限必须在 1~1000000 克");
            Invariant.check(maxCommentCodePoints >= 1 && maxCommentCodePoints <= 500,
                    ErrorCode.VALIDATION_FAILED, "留言上限必须在 1~500 码点");
            Invariant.check(maxRatingChars >= 1 && maxRatingChars <= 500,
                    ErrorCode.VALIDATION_FAILED, "评价上限必须在 1~500 字符");
            Invariant.check(maxOfferMessageChars >= 1 && maxOfferMessageChars <= 200,
                    ErrorCode.VALIDATION_FAILED, "议价留言上限必须在 1~200 字符");
        }
        public static PublishBounds defaults() {
            return new PublishBounds(0, null, 9, 1_000_000, 500, 500, 200);
        }
        public void validate() { }
    }

    // ------------------------------------------------------------------ 配置组

    /** 免费额度组。 */
    public record Quota(int freeListingQuota, boolean freeUnlimited, boolean membershipTriggerEnabled) {

        /** 与校园管理端输入框上限一致（≤999）；此前上限只存在于 UI，绕过页面直打 API 可设任意巨值。 */
        public static final int FREE_QUOTA_MAX = 999;

        public void validate() {
            Invariant.check(freeListingQuota >= 0, ErrorCode.VALIDATION_FAILED,
                    "免费在线额度不得为负: " + freeListingQuota);
            Invariant.check(freeListingQuota <= FREE_QUOTA_MAX, ErrorCode.VALIDATION_FAILED,
                    "免费在线额度不得超过 " + FREE_QUOTA_MAX + ": " + freeListingQuota);
        }

        /** "免费不限制"等价于把额度解释成无穷大。 */
        public boolean unlimited() {
            return freeUnlimited || freeListingQuota == 0;
        }
    }

    /** 会员产品组。 */
    public record Membership(List<Plan> plans) {

        public Membership {
            plans = plans == null ? List.of() : List.copyOf(plans);
        }

        public void validate() {
            Invariant.check(plans.size() <= MAX_PLANS, ErrorCode.VALIDATION_FAILED,
                    "会员产品最多 " + MAX_PLANS + " 个，收到 " + plans.size());
            long distinct = plans.stream().map(p -> p.planCode().name()).distinct().count();
            Invariant.check(distinct == plans.size(), ErrorCode.VALIDATION_FAILED, "会员产品周期不得重复");
            for (Plan plan : plans) {
                plan.validate();
            }
        }

        public Plan plan(PlanCode code) {
            return plans.stream().filter(p -> p.planCode() == code).findFirst().orElse(null);
        }
    }

    /** 单个会员产品：周期、启用、价格与加成额度全部配置。 */
    public record Plan(PlanCode planCode, boolean enabled, long priceAmountMinor, int bonusQuota,
                       int durationDays) {

        public void validate() {
            Objects.requireNonNull(planCode, "planCode");
            Invariant.check(priceAmountMinor >= 0, ErrorCode.VALIDATION_FAILED,
                    planCode + " 价格不得为负: " + priceAmountMinor);
            Invariant.check(priceAmountMinor <= 9_999_999, ErrorCode.VALIDATION_FAILED,
                    planCode + " 价格不得超过 9999999 分（¥99,999.99，与管理端输入框一致）: " + priceAmountMinor);
            Invariant.check(bonusQuota >= 0, ErrorCode.VALIDATION_FAILED,
                    planCode + " 加成额度不得为负: " + bonusQuota);
            Invariant.check(bonusQuota <= 999, ErrorCode.VALIDATION_FAILED,
                    planCode + " 加成额度不得超过 999（与管理端输入框一致）: " + bonusQuota);
            Invariant.check(durationDays >= 1, ErrorCode.VALIDATION_FAILED,
                    planCode + " 权益时长至少 1 天: " + durationDays);
            Invariant.check(durationDays <= 3650, ErrorCode.VALIDATION_FAILED,
                    planCode + " 权益时长不得超过 3650 天（与管理端输入框一致）: " + durationDays);
        }

        public boolean purchasable() {
            return enabled && priceAmountMinor > 0;
        }
    }

    /** 会员周期（契约枚举镜像）：默认时长只是展示参考，真实时长以配置行的 durationDays 为准。 */
    public enum PlanCode {
        MONTHLY, QUARTERLY, SEMESTER, YEARLY;

        public static PlanCode parse(String raw) {
            try {
                return PlanCode.valueOf(String.valueOf(raw).strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw ErrorCode.VALIDATION_FAILED.of("未知会员周期: " + raw);
            }
        }
    }

    /** 毕业季活动组：窗口可空表示半开边界，页面文案只渲染不硬编码。 */
    public record GraduationSeason(boolean enabled, Instant startsAt, Instant endsAt, int quota,
                                   boolean unlimited, String title, String announcement) {

        public void validate() {
            Invariant.check(quota >= 0, ErrorCode.VALIDATION_FAILED, "毕业季额度不得为负: " + quota);
            Invariant.check(quota <= 999, ErrorCode.VALIDATION_FAILED,
                    "毕业季额度不得超过 999（与管理端输入框一致）: " + quota);
            if (startsAt != null && endsAt != null) {
                Invariant.check(!endsAt.isBefore(startsAt), ErrorCode.VALIDATION_FAILED,
                        "毕业季结束时间不得早于开始时间");
            }
            Invariant.check(title == null || title.length() <= 64, ErrorCode.VALIDATION_FAILED,
                    "毕业季标题最长 64 字");
            Invariant.check(announcement == null || announcement.length() <= 500, ErrorCode.VALIDATION_FAILED,
                    "毕业季公告最长 500 字");
        }

        /** 活动窗口判定：enabled 是总开关，空边界表示该侧不设限。 */
        public boolean activeAt(Instant now) {
            if (!enabled) {
                return false;
            }
            if (startsAt != null && now.isBefore(startsAt)) {
                return false;
            }
            return endsAt == null || !now.isAfter(endsAt);
        }
    }

    /**
     * IM 保留组：{@code retentionDays} 由学校在 1~365 天内自定义（默认 90），到期后
     * {@code destroyEnabled=true} 时由 {@code ImRetentionDestroyWorker} 按该校实际的 cutoff 清空正文与附件、
     * 只留不可恢复的销毁审计元数据。
     *
     * <p>V-63（2026-11-07）：此前本组把 90 天/必须销毁写死为平台固定策略——管理与执行两侧都不读配置，
     * "可配置"只是空话。现改为真正的策略输入：设置值落库后由销毁 worker 逐租户读取并作为 cutoff 与开关；
     * 唯一的硬边界是取值域 1~365 天（0 或负数无法表达"立即/永久"，366+ 已超出本产品承诺的一年窗口）。
     * {@code destroyEnabled=false} 是"到期不销毁、继续保留"，不是"永久关闭保留期"——天数仍然要配置，
     * 页面必须给出合规提示，避免管理员以为关掉开关等于放弃保留策略。
     */
    public record ImRetention(int retentionDays, boolean destroyEnabled, int consultationFollowUpCooldownSeconds,
                              int consultationFirstContactDailyLimit) {

        /** 允许的最短保留期（天）。 */
        public static final int MIN_DAYS = 1;

        /** 允许的最长保留期（天）。 */
        public static final int MAX_DAYS = 365;

        public static final int MAX_CONSULTATION_FOLLOW_UP_SECONDS = 86_400;
        public static final int MAX_CONSULTATION_FIRST_CONTACT_DAILY = 100;

        public ImRetention(int retentionDays, boolean destroyEnabled) {
            this(retentionDays, destroyEnabled, 0, 0);
        }

        public void validate() {
            Invariant.check(retentionDays >= MIN_DAYS && retentionDays <= MAX_DAYS, ErrorCode.VALIDATION_FAILED,
                    "IM 保留天数必须在 " + MIN_DAYS + "~" + MAX_DAYS + " 天之间: " + retentionDays);
            Invariant.check(consultationFollowUpCooldownSeconds >= 0
                            && consultationFollowUpCooldownSeconds <= MAX_CONSULTATION_FOLLOW_UP_SECONDS,
                    ErrorCode.VALIDATION_FAILED, "商品咨询催问间隔必须在 0~86400 秒之间");
            Invariant.check(consultationFirstContactDailyLimit >= 0
                            && consultationFirstContactDailyLimit <= MAX_CONSULTATION_FIRST_CONTACT_DAILY,
                    ErrorCode.VALIDATION_FAILED, "陌生商品咨询每日上限必须在 0~100 次之间");
        }
    }

    /**
     * 商品审核组：开启后发布进入 REVIEWING，管理员通过才上架（执行文档阶段 5.8 审核策略）。
     * 默认关闭 = 发布即上架（V18 以来的现网行为）。
     */
    public record Moderation(boolean reviewEnabled, SecondhandPhotoReviewPolicy photoReview,
                             SecondhandLowPriceReviewPolicy lowPriceReview) {
        public Moderation {
            Objects.requireNonNull(photoReview, "photoReview");
            Objects.requireNonNull(lowPriceReview, "lowPriceReview");
        }

        public Moderation(boolean reviewEnabled, SecondhandPhotoReviewPolicy photoReview) {
            this(reviewEnabled, photoReview, SecondhandLowPriceReviewPolicy.DEFAULT);
        }

        public Moderation(boolean reviewEnabled) {
            this(reviewEnabled, SecondhandPhotoReviewPolicy.DEFAULT, SecondhandLowPriceReviewPolicy.DEFAULT);
        }


        public void validate() {
            // 布尔开关无取值域，占位校验点保持与其它配置组同形
        }
    }

    /**
     * 到期超额处理组（执行文档 §8.8）：会员到期/毕业季结束使额度回落时，对超额商品的策略。
     * 不存在"静默删除"选项——KEEP_ALL（全部保留豁免，发布闸停止新增）是默认；
     * DELIST_OLDEST = 超额商品按创建时间从旧到新自动下架至额度内 + keepRecentN 扩底，并通知卖家。
     */
    public record ExpiryHandling(Strategy overQuotaStrategy, int keepRecentN) {

        public void validate() {
            Objects.requireNonNull(overQuotaStrategy, "overQuotaStrategy");
            Invariant.check(keepRecentN >= 0 && keepRecentN <= 99, ErrorCode.VALIDATION_FAILED,
                    "keepRecentN 必须落在 0~99: " + keepRecentN);
        }

        public enum Strategy {
            /** 全部保留豁免：超额商品保持在架，发布闸停止新增（默认，不静默删除）。 */
            KEEP_ALL,
            /** 从旧到新自动下架至额度内（+keepRecentN 扩底），LOCKED 交易占用永不触碰。 */
            DELIST_OLDEST
        }
    }

    /**
     * 通知模板覆盖组（执行文档阶段 5.10）：按模板键覆盖二手通知的标题/正文。
     * 空列表 = 全部走内置文案；覆盖只改文案，不改触发规则与收件人——触发语义是代码事实。
     * 正文支持占位符（如 {orderId}/{quota}），由发送侧以 Notice params 替换，未知占位原样保留。
     */
    public record NotificationTemplates(List<TemplateOverride> overrides) {

        private static final int MAX_OVERRIDES = 8;

        public NotificationTemplates {
            overrides = overrides == null ? List.of() : List.copyOf(overrides);
        }

        public void validate() {
            Invariant.check(overrides.size() <= MAX_OVERRIDES, ErrorCode.VALIDATION_FAILED,
                    "通知模板覆盖最多 " + MAX_OVERRIDES + " 条: " + overrides.size());
            long distinct = overrides.stream().map(TemplateOverride::templateKey).distinct().count();
            Invariant.check(distinct == overrides.size(), ErrorCode.VALIDATION_FAILED, "模板键不得重复");
            overrides.forEach(TemplateOverride::validate);
        }
        public TemplateOverride overrideOf(String templateKey) {
            return overrides.stream().filter(o -> o.templateKey().equals(templateKey)).findFirst().orElse(null);
        }
    }

    /** 单条模板覆盖：title 必填，body 可空（空=只覆盖标题）。 */
    public record TemplateOverride(String templateKey, String title, String body) {

        public void validate() {
            Objects.requireNonNull(templateKey, "templateKey");
            Invariant.check(templateKey.length() >= 4 && templateKey.length() <= 40,
                    ErrorCode.VALIDATION_FAILED, "模板键长度必须落在 4~40: " + templateKey);
            Invariant.check(SecondhandNotificationKeys.isKnown(templateKey),
                    ErrorCode.VALIDATION_FAILED,
                    "未知通知模板键（保存后也不会生效）: " + templateKey
                            + "；可用键: " + String.join(", ", SecondhandNotificationKeys.ALL));
            Invariant.check(title != null && !title.isBlank() && title.length() <= 120,
                    ErrorCode.VALIDATION_FAILED, "模板标题必填且最长 120 字");
            Invariant.check(body == null || body.length() <= 300, ErrorCode.VALIDATION_FAILED,
                    "模板正文最长 300 字");
        }
    }
}
