package com.feige.v2.commerce.domain.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.Test;

class SecondhandChannelFeeCalculatorTest {

    private static final Money ZERO = Money.ZERO_CNY;

    @Test
    void allocatesWholeChannelCostWithLargestRemainderAndStableTieOrder() {
        var split = new SecondhandChannelFeeCalculator.Split(2_000, 3_000, 5_000);
        var sixty = SecondhandChannelFeeCalculator.allocate(Money.ofCnyMinor(60), split);
        assertThat(sixty.buyer()).isEqualTo(Money.ofCnyMinor(12));
        assertThat(sixty.seller()).isEqualTo(Money.ofCnyMinor(18));
        assertThat(sixty.platform()).isEqualTo(Money.ofCnyMinor(30));

        var one = SecondhandChannelFeeCalculator.allocate(Money.ofCnyMinor(1),
                new SecondhandChannelFeeCalculator.Split(5_000, 5_000, 0));
        assertThat(one.buyer()).isEqualTo(Money.ofCnyMinor(1));
        assertThat(one.seller()).isEqualTo(ZERO);
        assertThat(one.platform()).isEqualTo(ZERO);
    }

    @Test
    void pricesChannelCostOnFinalBuyerChargeWithoutFloatingPoint() {
        var contract = new SecondhandChannelFeeCalculator.Contract(60, ZERO,
                SecondhandChannelFeeCalculator.FeeBasis.FINAL_BUYER_CHARGE,
                new SecondhandChannelFeeCalculator.Split(5_000, 3_000, 2_000),
                ZERO);

        var quote = SecondhandChannelFeeCalculator.quote(Money.ofCnyMinor(100_000),
                Money.ofCnyMinor(100_000), Money.ofCnyMinor(120), contract);

        assertThat(quote.channelCost()).isEqualTo(Money.ofCnyMinor(602));
        assertThat(quote.shares().buyer()).isEqualTo(Money.ofCnyMinor(301));
        assertThat(quote.shares().seller()).isEqualTo(Money.ofCnyMinor(181));
        assertThat(quote.shares().platform()).isEqualTo(Money.ofCnyMinor(120));
        assertThat(quote.buyerCharge()).isEqualTo(Money.ofCnyMinor(100_301));
        assertThat(quote.sellerReceives()).isEqualTo(Money.ofCnyMinor(99_819));
        assertThat(quote.platformMargin()).isEqualTo(ZERO);
        assertThatThrownBy(() -> SecondhandChannelFeeCalculator.quote(Money.ofCnyMinor(100_000),
                Money.ofCnyMinor(100_000), ZERO, contract))
                .hasMessageContaining("-120");
    }

    @Test
    void supportsBuyerSellerAndPlatformPayingTheWholeCost() {
        var cost = Money.ofCnyMinor(60);
        assertThat(SecondhandChannelFeeCalculator.allocate(cost,
                new SecondhandChannelFeeCalculator.Split(10_000, 0, 0)).buyer()).isEqualTo(cost);
        assertThat(SecondhandChannelFeeCalculator.allocate(cost,
                new SecondhandChannelFeeCalculator.Split(0, 10_000, 0)).seller()).isEqualTo(cost);
        assertThat(SecondhandChannelFeeCalculator.allocate(cost,
                new SecondhandChannelFeeCalculator.Split(0, 0, 10_000)).platform()).isEqualTo(cost);
    }

    @Test
    void rejectsNegativeMarginAndInsufficientSellerProceeds() {
        var platformPays = new SecondhandChannelFeeCalculator.Contract(60, ZERO,
                SecondhandChannelFeeCalculator.FeeBasis.PRE_CHANNEL_CHARGE,
                new SecondhandChannelFeeCalculator.Split(0, 0, 10_000), ZERO);
        assertThatThrownBy(() -> SecondhandChannelFeeCalculator.quote(
                Money.ofCnyMinor(10_000), Money.ofCnyMinor(10_000), ZERO, platformPays))
                .hasMessageContaining("毛利底线");

        var sellerPays = new SecondhandChannelFeeCalculator.Contract(0, Money.ofCnyMinor(101),
                SecondhandChannelFeeCalculator.FeeBasis.PRE_CHANNEL_CHARGE,
                new SecondhandChannelFeeCalculator.Split(0, 10_000, 0), ZERO);
        assertThatThrownBy(() -> SecondhandChannelFeeCalculator.quote(
                Money.ofCnyMinor(100), Money.ofCnyMinor(100), ZERO, sellerPays))
                .hasMessageContaining("卖家到手");
    }

    @Test
    void rejectsInvalidSplitAndUnboundedFinalCharge() {
        assertThatThrownBy(() -> new SecondhandChannelFeeCalculator.Split(5_000, 5_000, 1))
                .isInstanceOf(RuntimeException.class);
        var noFinitePrice = new SecondhandChannelFeeCalculator.Contract(10_000, ZERO,
                SecondhandChannelFeeCalculator.FeeBasis.FINAL_BUYER_CHARGE,
                new SecondhandChannelFeeCalculator.Split(10_000, 0, 0), ZERO);
        assertThatThrownBy(() -> SecondhandChannelFeeCalculator.quote(
                Money.ofCnyMinor(100), Money.ofCnyMinor(100), ZERO, noFinitePrice))
                .hasMessageContaining("无法报价");
        assertThatThrownBy(() -> new SecondhandChannelFeeCalculator.Contract(0, ZERO,
                SecondhandChannelFeeCalculator.FeeBasis.PRE_CHANNEL_CHARGE,
                new SecondhandChannelFeeCalculator.Split(0, 0, 10_000), Money.ofCnyMinor(-1)))
                .hasMessageContaining("毛利底线");
    }

    @Test
    void rejectsAmountsThatCannotBeRepresentedInMinorUnits() {
        var buyerPays = new SecondhandChannelFeeCalculator.Contract(0, Money.ofCnyMinor(1),
                SecondhandChannelFeeCalculator.FeeBasis.PRE_CHANNEL_CHARGE,
                new SecondhandChannelFeeCalculator.Split(10_000, 0, 0), ZERO);
        assertThatThrownBy(() -> SecondhandChannelFeeCalculator.quote(
                Money.ofCnyMinor(Long.MAX_VALUE), ZERO, ZERO, buyerPays))
                .hasMessageContaining("无法报价");

        var costOverflows = new SecondhandChannelFeeCalculator.Contract(10_000,
                Money.ofCnyMinor(Long.MAX_VALUE),
                SecondhandChannelFeeCalculator.FeeBasis.PRE_CHANNEL_CHARGE,
                new SecondhandChannelFeeCalculator.Split(0, 0, 10_000), ZERO);
        assertThatThrownBy(() -> SecondhandChannelFeeCalculator.quote(
                Money.ofCnyMinor(1), ZERO, ZERO, costOverflows))
                .hasMessageContaining("无法报价");
    }

    @Test
    void solvesHighRateFinalChargeWithoutIterativeRoundingDrift() {
        var contract = new SecondhandChannelFeeCalculator.Contract(9_999, ZERO,
                SecondhandChannelFeeCalculator.FeeBasis.FINAL_BUYER_CHARGE,
                new SecondhandChannelFeeCalculator.Split(10_000, 0, 0), ZERO);
        var quote = SecondhandChannelFeeCalculator.quote(Money.ofCnyMinor(1),
                Money.ofCnyMinor(1), ZERO, contract);
        assertThat(quote.channelCost()).isEqualTo(Money.ofCnyMinor(5_000));
        assertThat(quote.buyerCharge()).isEqualTo(Money.ofCnyMinor(5_001));
    }
}
