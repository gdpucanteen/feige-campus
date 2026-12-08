package com.feige.v2.commerce.domain.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.DiscountType;
import com.feige.v2.commerce.domain.policy.SecondhandCampaignSchedule.Subsidy;
import com.feige.v2.commerce.port.SecondhandCampaignSubsidyRepository.BudgetSummary;
import com.feige.v2.commerce.port.SecondhandCampaignSubsidyRepository.QuoteBudget;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.Test;

class SecondhandCampaignSubsidyQuoteTest {

    private static final long TENANT = 9731;
    private static final String CAMPAIGN = "spring-sale";
    private static final PublicId BUYER = PublicId.random();

    @Test
    void fixedDiscountIsCappedByOrderAndRemainingBuyerLimit() {
        Subsidy rule = new Subsidy(true, 100_000, DiscountType.FIXED, 5_000, 3_000, 2_000);

        Money discount = SecondhandCampaignSubsidyQuote.calculate(rule, Money.ofCnyMinor(10_000),
                quoteBudget(100_000, 0, 500, 0));

        assertThat(discount).isEqualTo(Money.ofCnyMinor(1_500));
    }

    @Test
    void percentageDiscountUsesFloorRoundingAndOrderCap() {
        Subsidy rule = new Subsidy(true, 100_000, DiscountType.PERCENT_BPS, 1_250, 2_000, 20_000);

        Money discount = SecondhandCampaignSubsidyQuote.calculate(rule, Money.ofCnyMinor(9_999),
                quoteBudget(100_000, 0, 0, 0));

        assertThat(discount).isEqualTo(Money.ofCnyMinor(1_249));
    }

    @Test
    void insufficientAvailableBudgetRejectsWholeDiscountInsteadOfSilentlyReducingIt() {
        Subsidy rule = new Subsidy(true, 100_000, DiscountType.FIXED, 1_000, 1_000, 5_000);

        assertThatThrownBy(() -> SecondhandCampaignSubsidyQuote.calculate(rule, Money.ofCnyMinor(2_000),
                quoteBudget(999, 0, 0, 0)))
                .hasMessageContaining("专题补贴预算不足");
    }

    @Test
    void disabledRuleAndExhaustedBuyerLimitReturnNoDiscount() {
        assertThat(SecondhandCampaignSubsidyQuote.calculate(Subsidy.disabled(), Money.ofCnyMinor(2_000), null))
                .isEqualTo(Money.ZERO_CNY);

        Subsidy rule = new Subsidy(true, 100_000, DiscountType.FIXED, 1_000, 1_000, 1_000);
        assertThat(SecondhandCampaignSubsidyQuote.calculate(rule, Money.ofCnyMinor(2_000),
                quoteBudget(100_000, 0, 400, 600))).isEqualTo(Money.ZERO_CNY);
    }

    @Test
    void discountCannotExceedFrozenSellerNetThatBuyerEscrowMustAlsoFund() {
        Subsidy rule = new Subsidy(true, 100_000, DiscountType.FIXED, 5_000, 5_000, 5_000);

        Money discount = SecondhandCampaignSubsidyQuote.calculate(rule, Money.ofCnyMinor(10_000),
                Money.ofCnyMinor(800), quoteBudget(100_000, 0, 0, 0));

        assertThat(discount).isEqualTo(Money.ofCnyMinor(800));
    }

    private static QuoteBudget quoteBudget(long availableMinor, long buyerReservedMinor,
            long buyerRedeemedMinor, long buyerDisbursedMinor) {
        BudgetSummary budget = new BudgetSummary(TENANT, CAMPAIGN, 3, Money.ofCnyMinor(availableMinor),
                Money.ZERO_CNY, Money.ZERO_CNY, Money.ZERO_CNY, Money.ZERO_CNY, 4);
        return new QuoteBudget(budget, Money.ofCnyMinor(buyerReservedMinor),
                Money.ofCnyMinor(buyerRedeemedMinor), Money.ofCnyMinor(buyerDisbursedMinor), 2);
    }
}
