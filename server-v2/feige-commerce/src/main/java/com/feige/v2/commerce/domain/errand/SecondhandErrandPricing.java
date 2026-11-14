package com.feige.v2.commerce.domain.errand;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.money.Money;

/**
 * 二手闲置发起的跑腿「按重量档位定价 + 谁承担」（V164，取代 V159 的费用共担开关）。
 *
 * <p><b>这套规则只做三件事</b>：价目表按重量取价、谁付由发布商品时选、佣金已含在价里。
 * 没有分摊、没有买家自付上限、没有"发起人垫付再找对手方要"——owner 已明确把这些当作过度设计废掉。
 *
 * <p><b>为什么允许"取不到价"</b>：超过最重档位的物品本来就不该由系统贸然报价（床垫、整箱书）。
 * {@link #resolveFee(int)} 返回空，由调用方提示"超出配置范围、请联系客服人工报价"，
 * 而不是塞一个"最贵档"当兜底——那等于平台承诺了一个没人核算过的价格。
 *
 * <p><b>佣金口径</b>：价目表里的 {@code fee} 是<b>用户看到的整笔价</b>，骑手所得 = fee × (1 − platformCommissionBps)，
 * 佣金不需要在这里再算一遍（{@code CommercePolicy#riderEarning} 是唯一口径）。
 *
 * @param tiers             档位表（构造时按 {@code maxWeightGrams} 自动升序，第一档从 0 起算）
 * @param enabled           二手闲置是否启用"按档位价叫跑腿"
 * @param defaultFeeBearer  发布商品时的默认承担方
 */
public record SecondhandErrandPricing(
        List<WeightPriceTier> tiers,
        boolean enabled,
        FeeBearer defaultFeeBearer) {

    /** 单档跑腿费上限：200 元。防止后台误填天文数字把一次跑腿变成一笔巨款。 */
    public static final long FEE_CEILING_MINOR = 20_000L;

    /** 档位数量上限：8 档。再多运营自己也记不住，且后台表单会失控。 */
    public static final int MAX_TIERS = 8;

    /** 缺省价目表：≤1kg 3 元、≤3kg 5 元、≤5kg 8 元（owner 口述的三档）。缺行即按它读。 */
    public static final SecondhandErrandPricing DEFAULTS = new SecondhandErrandPricing(
            List.of(
                    new WeightPriceTier(1, 1_000, Money.ofCnyMinor(300L)),
                    new WeightPriceTier(2, 3_000, Money.ofCnyMinor(500L)),
                    new WeightPriceTier(3, 5_000, Money.ofCnyMinor(800L))),
            true,
            FeeBearer.SELLER);

    public SecondhandErrandPricing {
        Objects.requireNonNull(tiers, "tiers");
        Objects.requireNonNull(defaultFeeBearer, "defaultFeeBearer");
        if (tiers.size() > MAX_TIERS) {
            throw ErrorCode.VALIDATION_FAILED.of("重量档位最多 " + MAX_TIERS + " 档: " + tiers.size());
        }
        // 2026-11-09 owner 拍板：后台把档位顺序填反了，系统自动按重量排好，不报错；
        // 但两档上限相同仍要 400——那不是"顺序问题"，是同一段重量被定了两个价。
        List<WeightPriceTier> ordered = new ArrayList<>(tiers);
        ordered.sort(Comparator.comparingInt(WeightPriceTier::maxWeightGrams));
        int previousWeight = -1;
        for (WeightPriceTier tier : ordered) {
            if (tier.maxWeightGrams() == previousWeight) {
                throw ErrorCode.VALIDATION_FAILED.of("两档重量上限不能相同: " + tier.maxWeightGrams()
                        + "g 出现了两次，请合并成一档或改成不同上限");
            }
            previousWeight = tier.maxWeightGrams();
        }
        if (ordered.isEmpty() && enabled) {
            throw ErrorCode.VALIDATION_FAILED.of("启用重量计价时必须至少配置一个档位");
        }
        tiers = List.copyOf(ordered);
    }

    /** 谁承担跑腿费（发布商品时按商品选，默认取 {@link #defaultFeeBearer()}）。 */
    public enum FeeBearer {
        /** 卖家承担：首次发货从卖家结算款扣，交易完成后再呼叫由卖家现付。 */
        SELLER,
        /** 买家承担：下单时与商品款合并支付，钱随货款一起进担保。 */
        BUYER;

        /** 契约值解析：null/空串回落默认，非法值 400（不静默当成 SELLER）。 */
        public static FeeBearer parseOrThrow(String raw, FeeBearer fallback) {
            if (raw == null || raw.isBlank()) {
                return fallback;
            }
            for (FeeBearer value : values()) {
                if (value.name().equals(raw.trim())) {
                    return value;
                }
            }
            throw ErrorCode.VALIDATION_FAILED.of("运费承担方只能是 SELLER 或 BUYER: " + raw);
        }
    }

    /**
     * 一档价格。
     *
     * @param tierNo         档位序号（1 起）
     * @param maxWeightGrams 本档重量上限（克，含）
     * @param fee            本档跑腿费（分，佣金已含在价内）
     */
    public record WeightPriceTier(int tierNo, int maxWeightGrams, Money fee) {

        public WeightPriceTier {
            if (tierNo <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("档位序号必须从 1 开始: " + tierNo);
            }
            if (maxWeightGrams <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("档位重量上限必须为正: " + maxWeightGrams);
            }
            Objects.requireNonNull(fee, "fee");
            if (fee.isZero() || fee.minor() < 0) {
                throw ErrorCode.VALIDATION_FAILED.of("档位跑腿费必须为正: " + fee.minor());
            }
            if (fee.minor() > FEE_CEILING_MINOR) {
                throw ErrorCode.VALIDATION_FAILED.of("单笔跑腿费不得超过 ¥" + FEE_CEILING_MINOR / 100
                        + ": " + fee.minor());
            }
        }

        /** 每公斤单价（分/斤不做，统一按克换算），只用于后台提示"这档合不划算"。 */
        public long feePerKiloMinor() {
            return Math.round(fee.minor() * 1000.0 / maxWeightGrams);
        }
    }

    /**
     * 按重量取价：返回第一个"重量 ≤ 上限"的档位。
     *
     * <p>重量为 0（卖家没填）时返回空，由调用方按"按默认重量计费 + 提示"处理，
     * 不从 0 向上兜底——那会把"没填"伪装成"最轻档"，用户没机会看到提示。
     */
    public Optional<WeightPriceTier> resolveTier(int weightGrams) {
        if (weightGrams <= 0) {
            return Optional.empty();
        }
        return tiers.stream()
                .sorted(Comparator.comparingInt(WeightPriceTier::maxWeightGrams))
                .filter(tier -> weightGrams <= tier.maxWeightGrams())
                .findFirst();
    }

    /** 按重量取价（分）：超重或没填都返回空，语义见 {@link #resolveTier(int)}。 */
    public Optional<Money> resolveFee(int weightGrams) {
        return resolveTier(weightGrams).map(WeightPriceTier::fee);
    }

    /** 超过最重档？只在 {@link #enabled()} 时才有意义。 */
    public boolean overWeight(int weightGrams) {
        return weightGrams > heaviestGrams();
    }

    public int heaviestGrams() {
        return tiers.stream().mapToInt(WeightPriceTier::maxWeightGrams).max().orElse(0);
    }

    /** 入口闸：二手闲置发起的跑腿整体关闭时如实拒绝。 */
    public void requireEnabled() {
        if (!enabled) {
            throw ErrorCode.ACCESS_DENIED.of("二手闲置暂时不能叫跑腿，请联系管理员");
        }
    }

    /**
     * 档位序号压实：后台表单可能删了中间一档，落库前统一成 1..N（按重量升序输出）。
     *
     * <p>顺序在构造时已经自动排好（2026-11-09 owner 拍板：填反了系统排，不报错），
     * 这里只负责把序号补连续，保证删了中间一档也不会出现 1、3、5 这种空洞。
     */
    public SecondhandErrandPricing renumbered() {
        List<WeightPriceTier> sorted = new ArrayList<>(tiers);
        sorted.sort(Comparator.comparingInt(WeightPriceTier::maxWeightGrams));
        List<WeightPriceTier> result = new ArrayList<>(sorted.size());
        for (int index = 0; index < sorted.size(); index++) {
            WeightPriceTier tier = sorted.get(index);
            result.add(new WeightPriceTier(index + 1, tier.maxWeightGrams(), tier.fee()));
        }
        return new SecondhandErrandPricing(result, enabled, defaultFeeBearer);
    }
}
