package com.feige.v2.commerce.domain.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.Test;

class SecondhandCampaignSubsidyBudgetTest {

    @Test
    void availableBudgetIsAllocatedMinusReservedAndRedeemed() {
        var budget = new SecondhandCampaignSubsidyBudget(9731, "spring-sale", 4,
                Money.ofCnyMinor(10_000), Money.ofCnyMinor(2_000), Money.ofCnyMinor(3_000), 7);

        assertThat(budget.available()).isEqualTo(Money.ofCnyMinor(5_000));
    }

    @Test
    void reservationAndRedemptionPreserveBudgetConservation() {
        var budget = budget();

        var reserved = budget.reserve(Money.ofCnyMinor(1_500), 4);
        var redeemed = reserved.redeem(Money.ofCnyMinor(1_500));

        assertThat(reserved.reserved()).isEqualTo(Money.ofCnyMinor(1_500));
        assertThat(redeemed.reserved()).isEqualTo(Money.ZERO_CNY);
        assertThat(redeemed.redeemed()).isEqualTo(Money.ofCnyMinor(1_500));
        assertThat(redeemed.available()).isEqualTo(Money.ofCnyMinor(8_500));
        assertThat(redeemed.version()).isEqualTo(budget.version() + 2);
    }

    @Test
    void releaseAndRefundReversalReturnFundsWithoutExceedingOriginalBudget() {
        var configured = budget();
        var reserved = configured.reserve(Money.ofCnyMinor(2_000), 4);
        var released = reserved.release(Money.ofCnyMinor(2_000));
        var redeemed = released.reserve(Money.ofCnyMinor(2_000), 4).redeem(Money.ofCnyMinor(2_000));
        var reversed = redeemed.reverseRefund(Money.ofCnyMinor(700));

        assertThat(reversed.available()).isEqualTo(Money.ofCnyMinor(8_700));
        assertThat(reversed.redeemed()).isEqualTo(Money.ofCnyMinor(1_300));
        assertThat(reversed.allocated()).isEqualTo(Money.ofCnyMinor(10_000));
    }

    @Test
    void rejectsStaleRevisionInsufficientBudgetAndReducingBelowCommittedAmount() {
        assertThatThrownBy(() -> budget().reserve(Money.ofCnyMinor(1), 3))
                .hasMessageContaining("专题预算版本已变化");
        assertThatThrownBy(() -> budget().reserve(Money.ofCnyMinor(10_001), 4))
                .hasMessageContaining("专题补贴预算不足");
        var used = budget().reserve(Money.ofCnyMinor(2_000), 4).redeem(Money.ofCnyMinor(2_000));
        assertThatThrownBy(() -> used.configure(Money.ofCnyMinor(1_999), 5, used.version()))
                .hasMessageContaining("已预占或核销补贴高于新预算");
    }

    @Test
    void refundReversalCannotExceedRedeemedAmountAndRejectsOtherCurrencies() {
        var redeemed = budget().reserve(Money.ofCnyMinor(2_000), 4).redeem(Money.ofCnyMinor(2_000));

        assertThatThrownBy(() -> redeemed.reverseRefund(Money.ofCnyMinor(2_001)))
                .hasMessageContaining("退款冲回补贴超过已核销金额");
        assertThatThrownBy(() -> budget().reserve(Money.ofMinor(1, "USD"), 4))
                .hasMessageContaining("CNY");
    }

    @Test
    void buyerUsageEnforcesReservedPlusRedeemedCapAndTracksRefunds() {
        var usage = new SecondhandCampaignSubsidyBudget.BuyerUsage(9731, "spring-sale",
                com.feige.v2.kernel.id.PublicId.random(), Money.ZERO_CNY, Money.ofCnyMinor(500), 2);

        assertThatThrownBy(() -> usage.reserve(Money.ofCnyMinor(501), Money.ofCnyMinor(1_000)))
                .hasMessageContaining("专题单人补贴上限不足");
        var reserved = usage.reserve(Money.ofCnyMinor(500), Money.ofCnyMinor(1_000));
        var redeemed = reserved.redeem(Money.ofCnyMinor(500));
        var reversed = redeemed.reverseRefund(Money.ofCnyMinor(200));

        assertThat(reversed.reserved()).isEqualTo(Money.ZERO_CNY);
        assertThat(reversed.redeemed()).isEqualTo(Money.ofCnyMinor(800));
        assertThat(reversed.used()).isEqualTo(Money.ofCnyMinor(800));
    }

    @Test
    void settledRefundWaitsInPendingRestorationUntilFutureRevenueReturnsItToAvailable() {
        var reserved = budget().reserve(Money.ofCnyMinor(1_000), 4);
        var redeemed = reserved.redeem(Money.ofCnyMinor(1_000));
        var settled = redeemed.settle(Money.ofCnyMinor(1_000));
        var afterRefund = settled.reversePostSettlementRefund(Money.ofCnyMinor(400));

        assertThat(afterRefund.disbursed()).isEqualTo(Money.ofCnyMinor(600));
        assertThat(afterRefund.pendingRestoration()).isEqualTo(Money.ofCnyMinor(400));
        assertThat(afterRefund.available()).isEqualTo(Money.ofCnyMinor(9_000));
        assertThat(afterRefund.available().add(afterRefund.reserved()).add(afterRefund.redeemed())
                .add(afterRefund.disbursed()).add(afterRefund.pendingRestoration()))
                .isEqualTo(afterRefund.allocated());

        var restored = afterRefund.restorePending(Money.ofCnyMinor(400));
        assertThat(restored.pendingRestoration()).isEqualTo(Money.ZERO_CNY);
        assertThat(restored.available()).isEqualTo(Money.ofCnyMinor(9_400));
    }

    @Test
    void refundBeforeSettlementReturnsRedeemedSubsidyDirectlyToAvailable() {
        var redeemed = budget().reserve(Money.ofCnyMinor(1_000), 4).redeem(Money.ofCnyMinor(1_000));
        var refunded = redeemed.reversePreSettlementRefund(Money.ofCnyMinor(400));

        assertThat(refunded.redeemed()).isEqualTo(Money.ofCnyMinor(600));
        assertThat(refunded.pendingRestoration()).isEqualTo(Money.ZERO_CNY);
        assertThat(refunded.available()).isEqualTo(Money.ofCnyMinor(9_400));
    }

    @Test
    void reservationTracksPostSettlementRefundUntilEachRestorationCompletes() {
        var reservation = new SecondhandCampaignSubsidyBudget.Reservation(
                com.feige.v2.kernel.id.PublicId.random(), 9731, "spring-sale",
                com.feige.v2.kernel.id.PublicId.random(), com.feige.v2.kernel.id.PublicId.random(),
                4, Money.ofCnyMinor(1_000), Money.ZERO_CNY,
                SecondhandCampaignSubsidyBudget.ReservationState.RESERVED, 0)
                .redeem().settle().reverseRefund(Money.ofCnyMinor(300));

        assertThat(reservation.state()).isEqualTo(SecondhandCampaignSubsidyBudget.ReservationState.RESTORATION_PENDING);
        assertThat(reservation.pendingRestoration()).isEqualTo(Money.ofCnyMinor(300));
        var restored = reservation.restorePending(Money.ofCnyMinor(300));
        assertThat(restored.state()).isEqualTo(SecondhandCampaignSubsidyBudget.ReservationState.SETTLED);
        assertThat(restored.pendingRestoration()).isEqualTo(Money.ZERO_CNY);
        assertThatThrownBy(() -> reservation.restorePending(Money.ofCnyMinor(301)))
                .hasMessageContaining("超过该订单待恢复余额");
    }

    private static SecondhandCampaignSubsidyBudget budget() {
        return new SecondhandCampaignSubsidyBudget(9731, "spring-sale", 4,
                Money.ofCnyMinor(10_000), Money.ZERO_CNY, Money.ZERO_CNY, 1);
    }
}
