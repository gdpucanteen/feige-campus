package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.feige.v2.commerce.domain.policy.SecondhandFeeBreakdown;
import com.feige.v2.commerce.domain.policy.SecondhandFeeCalculator;
import com.feige.v2.commerce.domain.policy.SecondhandFeeSnapshot;
import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 担保放款额（{@code SecondhandFeeSnapshot.sellerNetOn}）的费用口径。
 *
 * <p>买家实付进担保户的是 {@code buyerTotal = 货款 + 买家服务费}，而卖家应得是
 * {@code sellerNet = 货款 − 卖家佣金}：买家服务费从设计上就是平台收入，任何情况下都不属于卖家。
 * 因此放款只能按<b>未退款比例</b>切 {@code sellerNet}，不能拿担保余额当货款去扣佣金——
 * 后者会把买家服务费按比例放给卖家（10000 货款 / 500 服务费 / 1000 佣金会放出 9450 而非 9000）。
 */
class SecondhandFeeSnapshotPayoutTest {

    private static final long TENANT = 101L;
    private static final Instant T0 = Instant.parse("2026-09-19T08:00:00Z");

    private static SecondhandFeeSnapshot snapshot(long itemMinor, int buyerFeeBps, int commissionBps) {
        SecondhandFeeBreakdown breakdown = SecondhandFeeCalculator.calculate(
                Money.ofCnyMinor(itemMinor), false,
                new SecondhandGlobalSettings.FeePolicy(buyerFeeBps, commissionBps, 0, 0));
        return SecondhandFeeSnapshot.of(TENANT, PublicId.random(), breakdown, T0);
    }

    @Test
    @DisplayName("无退款放款＝冻结的卖家净额：买家服务费一分都不进卖家账户")
    void fullReleasePaysFrozenSellerNet() {
        SecondhandFeeSnapshot fees = snapshot(10_000, 500, 1_000);
        assertThat(fees.buyerTotal()).isEqualTo(Money.ofCnyMinor(10_500));
        assertThat(fees.sellerNet()).isEqualTo(Money.ofCnyMinor(9_000));

        assertThat(fees.sellerNetOn(fees.buyerTotal()))
                .as("担保户里躺着 10500（含 500 买家服务费），卖家只该拿 9000")
                .isEqualTo(Money.ofCnyMinor(9_000));
    }

    @Test
    void campaignSubsidyFundsSellerDiscountWithoutChangingBuyerEscrowFeeAllocation() {
        SecondhandFeeBreakdown discounted = SecondhandFeeCalculator.calculate(
                Money.ofCnyMinor(10_000), false,
                new SecondhandGlobalSettings.FeePolicy(500, 1_000, 0, 0))
                .withSubsidyDiscount(Money.ofCnyMinor(2_000));
        SecondhandFeeSnapshot fees = SecondhandFeeSnapshot.of(TENANT, PublicId.random(), discounted, T0,
                null, null, null, "spring-sale", 7);

        assertThat(fees.buyerTotal()).isEqualTo(Money.ofCnyMinor(8_500));
        assertThat(fees.sellerNetOn(fees.buyerTotal())).isEqualTo(Money.ofCnyMinor(7_000));
        assertThat(fees.subsidyPayoutOn(fees.buyerTotal())).isEqualTo(Money.ofCnyMinor(2_000));
        assertThat(fees.platformFeeOn(fees.buyerTotal())).isEqualTo(Money.ofCnyMinor(1_500));
        assertThat(fees.sellerNetOn(Money.ofCnyMinor(4_250))).isEqualTo(Money.ofCnyMinor(3_500));
        assertThat(fees.subsidyPayoutOn(Money.ofCnyMinor(4_250))).isEqualTo(Money.ofCnyMinor(1_000));
    }

    @Test
    @DisplayName("零佣金但有买家服务费时，放款不得等于整个担保余额")
    void zeroCommissionStillExcludesBuyerServiceFee() {
        SecondhandFeeSnapshot fees = snapshot(10_000, 500, 0);

        assertThat(fees.sellerNetOn(Money.ofCnyMinor(10_500)))
                .as("佣金为 0 不是\"余额全给卖家\"——买家服务费仍是平台收入")
                .isEqualTo(Money.ofCnyMinor(10_000));
    }

    @Test
    @DisplayName("部分退款后按未退比例切卖家净额，而不是按余额扣佣金")
    void partialRefundScalesSellerNetProportionally() {
        SecondhandFeeSnapshot fees = snapshot(10_000, 500, 1_000);

        // 退款落账后担保户剩 7000（未退比例 7000/10500 = 2/3）
        assertThat(fees.sellerNetOn(Money.ofCnyMinor(7_000)))
                .isEqualTo(Money.ofCnyMinor(6_000));
    }

    @Test
    @DisplayName("买家服务费为 0 的既有链路保持不变（按货款比例扣佣 = 按净额比例放款）")
    void noBuyerFeeKeepsLegacyNumbers() {
        SecondhandFeeSnapshot fees = snapshot(10_000, 0, 200);
        assertThat(fees.sellerNet()).isEqualTo(Money.ofCnyMinor(9_800));

        // 类注释里那条 3000 分部分退款的算例：(10000−3000) × 98% = 6860
        assertThat(fees.sellerNetOn(Money.ofCnyMinor(7_000))).isEqualTo(Money.ofCnyMinor(6_860));
        assertThat(fees.sellerNetOn(Money.ofCnyMinor(10_000))).isEqualTo(Money.ofCnyMinor(9_800));
    }

    @Test
    @DisplayName("合票：跑腿费并进买家实付，卖家净额与平台收入都不含它")
    void errandFeeIsCollectedNotShared() {
        SecondhandFeeBreakdown base = SecondhandFeeCalculator.calculate(Money.ofCnyMinor(10_000), false,
                new SecondhandGlobalSettings.FeePolicy(500, 1_000, 0, 0));
        SecondhandFeeBreakdown merged = base.withErrandFee(Money.ofCnyMinor(300));

        assertThat(merged.buyerTotal()).isEqualTo(Money.ofCnyMinor(10_800));
        assertThat(merged.sellerNet()).isEqualTo(Money.ofCnyMinor(9_000));
        assertThat(merged.platformRevenue())
                .as("跑腿费是替骑手代收，不能计入平台佣金收入")
                .isEqualTo(Money.ofCnyMinor(1_500));
        assertThat(merged.errandFee()).isEqualTo(Money.ofCnyMinor(300));

        SecondhandFeeSnapshot snapshot = SecondhandFeeSnapshot.of(TENANT, PublicId.random(), merged, T0);
        assertThat(snapshot.sellerNetOn(snapshot.buyerTotal()))
                .as("担保户里躺着 10800，卖家仍只该拿 9000")
                .isEqualTo(Money.ofCnyMinor(9_000));
        assertThat(snapshot.platformFeeOn(Money.ofCnyMinor(10_800)))
                .as("佣金腿 = 担保余额 − 卖家净额 − 代收跑腿费：1500 而不是 1800")
                .isEqualTo(Money.ofCnyMinor(1_500));
        assertThat(snapshot.errandFeeOn(Money.ofCnyMinor(10_800)))
                .as("跑腿费全额留在担保护里，等骑手结算时才转出")
                .isEqualTo(Money.ofCnyMinor(300));
        assertThat(snapshot.platformFeeOn(Money.ofCnyMinor(7_200)))
                .as("部分退款：佣金 1500×2/3=1000、跑腿 300×2/3=200")
                .isEqualTo(Money.ofCnyMinor(1_000));
        assertThat(snapshot.sellerNetOn(Money.ofCnyMinor(7_200))
                .add(snapshot.platformFeeOn(Money.ofCnyMinor(7_200)))
                .add(snapshot.errandFeeOn(Money.ofCnyMinor(7_200))).minor())
                .as("卖家净额 + 平台佣金 + 代收跑腿费 = 担保余额，一分不差")
                .isEqualTo(7_200L);
        assertThat(snapshot.sellerNetOn(Money.ofCnyMinor(7_200)))
                .as("部分退款按未退比例切卖家净额（跑腿费同比例退回买家，卖家不多拿也不少拿）")
                .isEqualTo(Money.ofCnyMinor(6_000));
    }

    @Test
    @DisplayName("小额部分退款按最大余数法分配，三项独立 HALF_UP 不得把担保余额分超")
    void tinyPartialBalanceUsesLargestRemainderAllocation() {
        SecondhandFeeBreakdown breakdown = new SecondhandFeeBreakdown(
                Money.ofCnyMinor(2), Money.ZERO_CNY, Money.ofCnyMinor(1),
                Money.ofCnyMinor(3), Money.ofCnyMinor(1), Money.ofCnyMinor(1), Money.ofCnyMinor(1));
        SecondhandFeeSnapshot fees = SecondhandFeeSnapshot.of(TENANT, PublicId.random(), breakdown, T0);
        Money held = Money.ofCnyMinor(2);

        Money seller = fees.sellerNetOn(held);
        Money platform = fees.platformFeeOn(held);
        Money errand = fees.errandFeeOn(held);

        assertThat(seller.add(platform).add(errand))
                .as("最大余数法只分配现有余额，不能出现 1+1+1 > 2")
                .isEqualTo(held);
        assertThat(seller.minor() + platform.minor() + errand.minor()).isEqualTo(2L);
        assertThat(fees.sellerNetOn(fees.buyerTotal())).isEqualTo(Money.ofCnyMinor(1));
        assertThat(fees.platformFeeOn(fees.buyerTotal())).isEqualTo(Money.ofCnyMinor(1));
        assertThat(fees.errandFeeOn(fees.buyerTotal())).isEqualTo(Money.ofCnyMinor(1));
    }

    @Test
    @DisplayName("全额退款后担保余额为 0，放款为 0 而不是抛异常")
    void fullyRefundedBalancePaysNothing() {
        assertThat(snapshot(10_000, 500, 1_000).sellerNetOn(Money.ofCnyMinor(0)))
                .isEqualTo(Money.ofCnyMinor(0));
    }

    @Test
    @DisplayName("卖家包邮：平台垫付的那一趟从卖家净额扣回；不够扣就扣到 0，不放负款")
    void sellerAdvanceIsRecoveredFromPayout() {
        SecondhandFeeSnapshot fees = snapshot(10_000, 500, 1_000);

        assertThat(fees.payoutOn(Money.ofCnyMinor(10_500), Money.ofCnyMinor(500)))
                .as("冻结净额 9000 − 垫付 500")
                .isEqualTo(Money.ofCnyMinor(8_500));
        assertThat(fees.payoutOn(Money.ofCnyMinor(10_500), Money.ZERO_CNY))
                .isEqualTo(Money.ofCnyMinor(9_000));
        assertThat(fees.payoutOn(Money.ofCnyMinor(10_500), Money.ofCnyMinor(20_000)))
                .as("扣到 0 为止，差额记平台售后成本")
                .isEqualTo(Money.ofCnyMinor(0));
        // 部分退款时先按未退比例切净额，再扣垫付：7000/10500 的净额是 6000
        assertThat(fees.payoutOn(Money.ofCnyMinor(7_000), Money.ofCnyMinor(500)))
                .isEqualTo(Money.ofCnyMinor(5_500));
    }

}
