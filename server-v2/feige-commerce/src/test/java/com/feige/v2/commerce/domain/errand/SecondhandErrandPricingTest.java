package com.feige.v2.commerce.domain.errand;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.FeeBearer;
import com.feige.v2.commerce.domain.errand.SecondhandErrandPricing.WeightPriceTier;
import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * V164 重量档位定价：钉住"边界含在上限内""超重取不到价""没填重量不猜"这三件容易写错的事。
 *
 * <p>这些用例只用领域模型，不碰库、不碰控制器——取价口径错了，后面所有发单金额都错，
 * 所以边界值必须在这一层被钉死。
 */
class SecondhandErrandPricingTest {

    private static final SecondhandErrandPricing PRICING = SecondhandErrandPricing.DEFAULTS;

    @Test
    @DisplayName("边界含在上限内：1000g 命中 1kg 档，1001g 落到 3kg 档")
    void weightBoundaryIsInclusive() {
        assertThat(PRICING.resolveFee(1_000)).contains(Money.ofCnyMinor(300L));
        assertThat(PRICING.resolveFee(1_001)).contains(Money.ofCnyMinor(500L));
        assertThat(PRICING.resolveFee(3_000)).contains(Money.ofCnyMinor(500L));
        assertThat(PRICING.resolveFee(3_001)).contains(Money.ofCnyMinor(800L));
        assertThat(PRICING.resolveFee(5_000)).contains(Money.ofCnyMinor(800L));
    }

    @Test
    @DisplayName("超过最重档取不到价：不兜一个最贵档，交给调用方提示人工报价")
    void overweightHasNoPrice() {
        assertThat(PRICING.resolveFee(5_001)).isEmpty();
        assertThat(PRICING.overWeight(5_001)).isTrue();
        assertThat(PRICING.overWeight(5_000)).isFalse();
        assertThat(PRICING.heaviestGrams()).isEqualTo(5_000);
    }

    @Test
    @DisplayName("没填重量（0 或负）取不到价：不能把'没填'伪装成最轻档")
    void missingWeightHasNoPrice() {
        assertThat(PRICING.resolveFee(0)).isEmpty();
        assertThat(PRICING.resolveFee(-1)).isEmpty();
    }

    @Test
    @DisplayName("档位序号有空洞时落库前会被压实成 1..N（重量已经是升序）")
    void renumberCompactsTierNumbers() {
        SecondhandErrandPricing gapped = new SecondhandErrandPricing(
                List.of(new WeightPriceTier(7, 1_000, Money.ofCnyMinor(300L)),
                        new WeightPriceTier(9, 5_000, Money.ofCnyMinor(800L))),
                true, FeeBearer.SELLER);
        assertThat(gapped.tiers()).extracting(WeightPriceTier::tierNo).containsExactly(7, 9);

        SecondhandErrandPricing compacted = gapped.renumbered();
        assertThat(compacted.tiers()).extracting(WeightPriceTier::tierNo).containsExactly(1, 2);
        assertThat(compacted.tiers()).extracting(WeightPriceTier::maxWeightGrams).containsExactly(1_000, 5_000);
    }

    @Test
    @DisplayName("重量填反了自动按升序排好；两档上限相同/费用为零/超上限 构造即失败")
    void tierOrderIsAutoSortedButDuplicatesAreRejected() {
        SecondhandErrandPricing unsorted = new SecondhandErrandPricing(
                List.of(new WeightPriceTier(5, 5_000, Money.ofCnyMinor(800L)),
                        new WeightPriceTier(2, 1_000, Money.ofCnyMinor(300L))),
                true, FeeBearer.SELLER);
        assertThat(unsorted.tiers()).extracting(WeightPriceTier::maxWeightGrams).containsExactly(1_000, 5_000);

        assertThatThrownBy(() -> new SecondhandErrandPricing(
                List.of(new WeightPriceTier(1, 3_000, Money.ofCnyMinor(500L)),
                        new WeightPriceTier(2, 3_000, Money.ofCnyMinor(600L))),
                true, FeeBearer.SELLER)).hasMessageContaining("不能相同");
        assertThatThrownBy(() -> new WeightPriceTier(1, 1_000, Money.ZERO_CNY))
                .hasMessageContaining("必须为正");
        assertThatThrownBy(() -> new WeightPriceTier(1, 1_000, Money.ofCnyMinor(20_001L)))
                .hasMessageContaining("不得超过");
    }

    @Test
    @DisplayName("启用但一档都没有 → 构造失败；停用则允许空档位")
    void enabledRequiresAtLeastOneTier() {
        assertThatThrownBy(() -> new SecondhandErrandPricing(List.of(), true, FeeBearer.SELLER))
                .hasMessageContaining("至少配置一个档位");
        assertThat(new SecondhandErrandPricing(List.of(), false, FeeBearer.SELLER).tiers()).isEmpty();
    }

    @Test
    @DisplayName("承担方解析：空值回落默认、非法值报错（不静默当成卖家承担）")
    void feeBearerParsing() {
        assertThat(FeeBearer.parseOrThrow(null, FeeBearer.SELLER)).isEqualTo(FeeBearer.SELLER);
        assertThat(FeeBearer.parseOrThrow("  ", FeeBearer.BUYER)).isEqualTo(FeeBearer.BUYER);
        assertThat(FeeBearer.parseOrThrow("BUYER", FeeBearer.SELLER)).isEqualTo(FeeBearer.BUYER);
        assertThatThrownBy(() -> FeeBearer.parseOrThrow("RIDER", FeeBearer.SELLER))
                .hasMessageContaining("SELLER 或 BUYER");
    }

    @Test
    @DisplayName("关闭时下单闸如实拒绝，不静默降级")
    void disabledEntryIsRejected() {
        SecondhandErrandPricing disabled = new SecondhandErrandPricing(
                SecondhandErrandPricing.DEFAULTS.tiers(), false, FeeBearer.SELLER);
        assertThatThrownBy(disabled::requireEnabled).hasMessageContaining("暂时不能叫跑腿");
    }
}
