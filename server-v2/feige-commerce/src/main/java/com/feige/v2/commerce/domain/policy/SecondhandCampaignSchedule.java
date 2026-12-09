package com.feige.v2.commerce.domain.policy;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/** School-scoped editorial placements. A saved schedule never changes listing or order state. */
public record SecondhandCampaignSchedule(List<Campaign> campaigns) {

    public static final int MAX_CAMPAIGNS = 20;
    public static final int MAX_CATEGORIES = 20;
    public static final int MAX_LISTINGS = 30;

    public SecondhandCampaignSchedule {
        Invariant.check(campaigns != null && campaigns.size() <= MAX_CAMPAIGNS
                        && campaigns.stream().allMatch(Objects::nonNull),
                ErrorCode.VALIDATION_FAILED, "每校最多配置 20 个有效专题行");
        campaigns = List.copyOf(campaigns);
        Invariant.check(campaigns.stream().map(Campaign::key).distinct().count() == campaigns.size(),
                ErrorCode.VALIDATION_FAILED, "专题编码不得重复");
        for (Position position : Position.values()) {
            var windows = campaigns.stream().filter(row -> row.enabled() && row.position() == position)
                    .sorted(Comparator.comparing(Campaign::startsAt)).toList();
            for (int i = 1; i < windows.size(); i++) {
                var previous = windows.get(i - 1);
                var current = windows.get(i);
                Invariant.check(!current.startsAt().isBefore(previous.endsAt()), ErrorCode.VALIDATION_FAILED,
                        "专题展示位排期冲突：" + previous.key() + " / " + current.key());
            }
        }
    }

    public List<Campaign> activeAt(Instant instant) {
        Objects.requireNonNull(instant, "instant");
        return campaigns.stream().filter(row -> row.activeAt(instant)).toList();
    }

    public static SecondhandCampaignSchedule empty() {
        return new SecondhandCampaignSchedule(List.of());
    }

    public enum Position { MARKET_HOME, LOWCODE_ENTRY }
    public enum ItemKind { ALL, PAID, FREE_GIFT }
    public enum DiscountType { FIXED, PERCENT_BPS }

    /** School- and campaign-scoped subsidy limits, expressed in minor currency units. */
    public record Subsidy(boolean enabled, long totalBudgetMinor, DiscountType discountType, long discountValue,
                          long perOrderCapMinor, long perBuyerCapMinor) {

        public Subsidy {
            Invariant.check(totalBudgetMinor >= 0 && discountValue >= 0 && perOrderCapMinor >= 0
                            && perBuyerCapMinor >= 0 && discountType != null,
                    ErrorCode.VALIDATION_FAILED, "专题补贴金额和折扣配置无效");
            if (enabled) {
                Invariant.check(totalBudgetMinor > 0 && perOrderCapMinor > 0 && perBuyerCapMinor > 0
                                && discountValue > 0,
                        ErrorCode.VALIDATION_FAILED, "启用专题补贴须配置预算、折扣和订单及买家上限");
                if (discountType == DiscountType.PERCENT_BPS) {
                    Invariant.check(discountValue <= 10_000, ErrorCode.VALIDATION_FAILED,
                            "专题折扣比例不得超过 10000 基点");
                }
            }
        }

        public static Subsidy disabled() {
            return new Subsidy(false, 0, DiscountType.FIXED, 0, 0, 0);
        }
    }

    public record Campaign(String key, String title, Position position, boolean enabled, Instant startsAt,
                           Instant endsAt, List<String> categoryCodes, ItemKind itemKind, List<PublicId> listingIds,
                           Subsidy subsidy, PublicId campusId) {

        public Campaign(String key, String title, Position position, boolean enabled, Instant startsAt,
                Instant endsAt, List<String> categoryCodes, ItemKind itemKind, List<PublicId> listingIds,
                Subsidy subsidy) {
            this(key, title, position, enabled, startsAt, endsAt, categoryCodes, itemKind, listingIds, subsidy, null);
        }

        public Campaign(String key, String title, Position position, boolean enabled, Instant startsAt,
                Instant endsAt, List<String> categoryCodes, ItemKind itemKind, List<PublicId> listingIds) {
            this(key, title, position, enabled, startsAt, endsAt, categoryCodes, itemKind, listingIds,
                    Subsidy.disabled());
        }

        public Campaign {
            Invariant.check(key != null && key.matches("[a-z][a-z0-9-]{0,31}"),
                    ErrorCode.VALIDATION_FAILED, "专题编码须为 1～32 位小写字母、数字或连字符，并以字母开头");
            title = title == null ? "" : title.strip();
            Invariant.check(!title.isEmpty() && title.codePointCount(0, title.length()) <= 64,
                    ErrorCode.VALIDATION_FAILED, "专题标题须为 1～64 字");
            Invariant.check(position != null && itemKind != null, ErrorCode.VALIDATION_FAILED, "请选择专题展示位和商品类型");
            Objects.requireNonNull(subsidy, "subsidy");
            Invariant.check(startsAt != null && endsAt != null && startsAt.isBefore(endsAt),
                    ErrorCode.VALIDATION_FAILED, "专题结束时间须晚于开始时间");
            Invariant.check(categoryCodes != null && categoryCodes.size() <= MAX_CATEGORIES
                            && categoryCodes.stream().allMatch(code -> code != null && code.matches("[A-Z][A-Z0-9_]{0,31}"))
                            && categoryCodes.stream().distinct().count() == categoryCodes.size(),
                    ErrorCode.VALIDATION_FAILED, "专题类目须为不重复的有效类目编码，最多 20 个");
            Invariant.check(listingIds != null && listingIds.size() <= MAX_LISTINGS
                            && listingIds.stream().allMatch(Objects::nonNull)
                            && listingIds.stream().distinct().count() == listingIds.size()
                            && (!enabled || !listingIds.isEmpty()),
                    ErrorCode.VALIDATION_FAILED, "精选商品不得重复，最多 30 件，启用后至少需要 1 件");
            categoryCodes = List.copyOf(categoryCodes);
            listingIds = List.copyOf(listingIds);
        }

        private boolean activeAt(Instant at) {
            return enabled && !at.isBefore(startsAt) && at.isBefore(endsAt);
        }

        public boolean acceptsKind(boolean freeGift) {
            return switch (itemKind) {
                case ALL -> true;
                case PAID -> !freeGift;
                case FREE_GIFT -> freeGift;
            };
        }

        public boolean acceptsCampus(PublicId listingCampusId) {
            return campusId == null || campusId.equals(listingCampusId);
        }
    }
}
