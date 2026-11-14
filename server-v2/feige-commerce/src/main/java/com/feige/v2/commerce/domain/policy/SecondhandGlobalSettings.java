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
                                       NotificationTemplates notificationTemplates, FeePolicy feePolicy) {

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
        quota.validate();
        membership.validate();
        graduationSeason.validate();
        imRetention.validate();
        moderation.validate();
        expiryHandling.validate();
        notificationTemplates.validate();
        feePolicy.validate();
    }

    /** Backward-compatible constructor for callers without fee configuration. */
    public SecondhandGlobalSettings(
            Quota quota,
            Membership membership,
            GraduationSeason graduationSeason,
            ImRetention imRetention,
            Moderation moderation,
            ExpiryHandling expiryHandling,
            NotificationTemplates notificationTemplates) {
        this(quota, membership, graduationSeason, imRetention, moderation,
                expiryHandling, notificationTemplates, FeePolicy.defaults());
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
                FeePolicy.defaults());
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
            int memberCommissionDiscountBps) {

        public static final int BASIS_POINTS_MAX = 10_000;

        public FeePolicy {
            validateBasisPoints("buyerServiceFeeBps", buyerServiceFeeBps);
            validateBasisPoints("sellerCommissionBps", sellerCommissionBps);
            validateBasisPoints("memberServiceFeeDiscountBps", memberServiceFeeDiscountBps);
            validateBasisPoints("memberCommissionDiscountBps", memberCommissionDiscountBps);
        }

        public static FeePolicy defaults() {
            return new FeePolicy(0, 0, 0, 0);
        }

        public void validate() {
            validateBasisPoints("buyerServiceFeeBps", buyerServiceFeeBps);
            validateBasisPoints("sellerCommissionBps", sellerCommissionBps);
            validateBasisPoints("memberServiceFeeDiscountBps", memberServiceFeeDiscountBps);
            validateBasisPoints("memberCommissionDiscountBps", memberCommissionDiscountBps);
        }

        private static void validateBasisPoints(String name, int value) {
            Invariant.check(value >= 0 && value <= BASIS_POINTS_MAX, ErrorCode.VALIDATION_FAILED,
                    name + " must be between 0 and " + BASIS_POINTS_MAX + " basis points: " + value);
        }
    }
    // ------------------------------------------------------------------ 配置组

    /** 免费额度组。 */
    public record Quota(int freeListingQuota, boolean freeUnlimited, boolean membershipTriggerEnabled) {

        public void validate() {
            Invariant.check(freeListingQuota >= 0, ErrorCode.VALIDATION_FAILED,
                    "免费在线额度不得为负: " + freeListingQuota);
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
            Invariant.check(bonusQuota >= 0, ErrorCode.VALIDATION_FAILED,
                    planCode + " 加成额度不得为负: " + bonusQuota);
            Invariant.check(durationDays >= 1, ErrorCode.VALIDATION_FAILED,
                    planCode + " 权益时长至少 1 天: " + durationDays);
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
    public record ImRetention(int retentionDays, boolean destroyEnabled) {

        /** 允许的最短保留期（天）。 */
        public static final int MIN_DAYS = 1;

        /** 允许的最长保留期（天）。 */
        public static final int MAX_DAYS = 365;

        public void validate() {
            Invariant.check(retentionDays >= MIN_DAYS && retentionDays <= MAX_DAYS, ErrorCode.VALIDATION_FAILED,
                    "IM 保留天数必须在 " + MIN_DAYS + "~" + MAX_DAYS + " 天之间: " + retentionDays);
        }
    }

    /**
     * 商品审核组：开启后发布进入 REVIEWING，管理员通过才上架（执行文档阶段 5.8 审核策略）。
     * 默认关闭 = 发布即上架（V18 以来的现网行为）。
     */
    public record Moderation(boolean reviewEnabled) {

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
