package com.feige.v2.commerce.domain.policy;

import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.Test;

class SecondhandFeeBreakdownSubsidyTest {

    @Test
    void subsidyDiscountReducesOnlyBuyerPayableAndKeepsSellerAndPlatformFactsFrozen() {
        var fees = SecondhandFeeCalculator.calculate(Money.ofCnyMinor(10_000), false,
                new SecondhandGlobalSettings.FeePolicy(500, 1_000, 0, 0))
                .withErrandFee(Money.ofCnyMinor(300))
                .withSubsidyDiscount(Money.ofCnyMinor(2_000));

        assertThat(fees.itemAmount()).isEqualTo(Money.ofCnyMinor(10_000));
        assertThat(fees.buyerTotal()).isEqualTo(Money.ofCnyMinor(8_800));
        assertThat(fees.sellerNet()).isEqualTo(Money.ofCnyMinor(9_000));
        assertThat(fees.sellerCommission()).isEqualTo(Money.ofCnyMinor(1_000));
        assertThat(fees.platformRevenue()).isEqualTo(Money.ofCnyMinor(1_500));
        assertThat(fees.errandFee()).isEqualTo(Money.ofCnyMinor(300));
        assertThat(fees.subsidyDiscount()).isEqualTo(Money.ofCnyMinor(2_000));
    }
}
