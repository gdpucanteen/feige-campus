package com.feige.v2.commerce.domain.policy;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.Test;

class SecondhandFeeCalculatorTest {

    @Test
    void calculatesBuyerFeeSellerCommissionAndMemberDiscountInMinorUnits() {
        SecondhandGlobalSettings.FeePolicy policy = new SecondhandGlobalSettings.FeePolicy(
                500, 300, 2_000, 2_000);

        SecondhandFeeBreakdown result = SecondhandFeeCalculator.calculate(
                Money.ofCnyMinor(10_000), true, policy);

        assertThat(result.itemAmount()).isEqualTo(Money.ofCnyMinor(10_000));
        assertThat(result.buyerServiceFee()).isEqualTo(Money.ofCnyMinor(400));
        assertThat(result.sellerCommission()).isEqualTo(Money.ofCnyMinor(240));
        assertThat(result.buyerTotal()).isEqualTo(Money.ofCnyMinor(10_400));
        assertThat(result.sellerNet()).isEqualTo(Money.ofCnyMinor(9_760));
        assertThat(result.platformRevenue()).isEqualTo(Money.ofCnyMinor(640));
    }

    @Test
    void rejectsInvalidBasisPoints() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                new SecondhandGlobalSettings.FeePolicy(10_001, 0, 0, 0))
                .isInstanceOf(RuntimeException.class);
    }
}
