package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.support.MoneyWorld;

/**
 * 提现闸门的第二个减项：卖家售后欠款（V177，设计文档 §12.2）。
 *
 * <p>冻结（V173）是"暂时扣着"，欠款是"已经该退给买家、还没退成"——两者都得从可提额里扣掉，
 * 否则"提现跑路"就是逃债的最优解。这里用真钱包服务 + 接线位验证扣减与话术。
 */
@DisplayName("提现闸门：可提现 = 可用 − 售后冻结 − 售后欠款")
class WithdrawalSellerDebtGateTest {

    private final MoneyWorld world = new MoneyWorld();
    private final PublicId seller = PublicId.random();
    private final PublicId operator = PublicId.random();

    @Test
    @DisplayName("欠款 ¥30 从可提额里扣掉：能提 ¥20，提 ¥30 被拒且话术说明是欠款不是冻结")
    void sellerDebtReducesWithdrawableAndIsExplained() {
        var wallet = world.userWallet(TENANT, seller);
        world.paidTopUp(seller, wallet.accountId(), 5_000);
        world.wallet.setSellerDebts((tenantId, walletAccountId) ->
                walletAccountId.equals(wallet.accountId()) ? cny(3_000) : Money.ZERO_CNY);

        // 可用 50 − 欠款 30 = 可提 20：提 30 必须被拒（钱要先留给买家）。
        Throwable rejected = catchThrowable(() -> world.wallet.requestWithdrawal(TENANT, wallet.accountId(),
                cny(3_000), world.nextKey("withdraw-over-debt"), operator, "t"));
        assertThat(rejected).isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.WITHDRAW_INSUFFICIENT_BALANCE);
        assertThat(((V2Exception) rejected).detail())
                .as("话术必须点明这是售后欠款，不能让卖家以为钱被永久扣走")
                .contains("售后欠款");

        var ok = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(2_000),
                world.nextKey("withdraw-within-debt"), operator, "t");
        assertThat(ok.state()).isNotNull();
        assertThat(world.frozen(wallet.accountId())).as("只冻结能提的那部分").isEqualTo(cny(2_000));
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(3_000));
    }

    @Test
    @DisplayName("欠款超过可用余额：可提额为 0，一分钱都提不出来（但余额不动）")
    void debtBeyondBalanceBlocksEveryWithdrawalWithoutTouchingFunds() {
        var wallet = world.userWallet(TENANT, seller);
        world.paidTopUp(seller, wallet.accountId(), 1_000);
        world.wallet.setSellerDebts((tenantId, walletAccountId) ->
                walletAccountId.equals(wallet.accountId()) ? cny(4_000) : Money.ZERO_CNY);

        Throwable rejected = catchThrowable(() -> world.wallet.requestWithdrawal(TENANT, wallet.accountId(),
                cny(100), world.nextKey("withdraw-nothing-left"), operator, "t"));
        assertThat(rejected).isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.WITHDRAW_INSUFFICIENT_BALANCE);

        assertThat(world.available(wallet.accountId())).as("被拒的提现不冻结、不扣钱").isEqualTo(cny(1_000));
        assertThat(world.frozen(wallet.accountId())).isEqualTo(Money.ZERO_CNY);
    }
}
