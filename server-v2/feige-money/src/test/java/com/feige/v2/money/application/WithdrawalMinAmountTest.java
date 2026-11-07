package com.feige.v2.money.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.domain.wallet.WalletAccount;
import com.feige.v2.money.support.MoneyWorld;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * money.withdrawalMinAmountMinor 回归测试（2026-11-08 缺口修复）。
 *
 * <p>修复前：服务端对提现金额零校验——绕过小程序直接打 API 可提 1 分钱，前端写死 ¥1 是唯一设防。
 * 修复后：挂 forum_setting 键热读（缺省 100 分=¥1，0=不限制），校验位于一切资金动作之前，
 * 低于门槛如实拒绝——不冻结资金、不产生账变/结算单。
 */
@DisplayName("money.withdrawalMinAmountMinor：单笔提现最低金额 fail-closed 校验")
class WithdrawalMinAmountTest {

    private final MoneyWorld world = new MoneyWorld();
    private final PublicId owner = PublicId.random();
    private final PublicId operator = PublicId.random();

    private long available(PublicId wallet) {
        return world.walletStore.find(wallet).map(WalletAccount::available)
                .orElseThrow().minor();
    }

    private int settlementCount() {
        return world.settlementStore.all().size();
    }

    @Test
    @DisplayName("低于门槛如实拒绝且不冻结资金/不产生结算单；等于门槛正常冻结")
    void belowMinRejectedWithoutFundMutation() {
        PublicId wallet = world.userWallet(MoneyWorld.TENANT, owner).accountId();
        world.paidTopUp(owner, wallet, 5_000);
        long before = available(wallet);
        int settlementsBefore = settlementCount();

        world.wallet.setWithdrawalMinAmountMinor(() -> 500);
        assertThatThrownBy(() -> world.wallet.requestWithdrawal(MoneyWorld.TENANT, wallet, MoneyWorld.cny(100),
                world.nextKey("withdraw"), operator, "trace-below-min"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThat(available(wallet)).as("低于门槛不得冻结资金").isEqualTo(before);
        assertThat(settlementCount()).as("低于门槛不得产生结算单").isEqualTo(settlementsBefore);

        // 等于门槛的申请放行：正常冻结，可用余额减少
        assertThatCode(() -> world.wallet.requestWithdrawal(MoneyWorld.TENANT, wallet, MoneyWorld.cny(500),
                world.nextKey("withdraw"), operator, "trace-at-min")).doesNotThrowAnyException();
        assertThat(available(wallet)).as("等于门槛应正常冻结").isLessThan(before);
    }

    @Test
    @DisplayName("0=不限制：1 分钱的提现也应放行")
    void zeroMeansNoLimit() {
        PublicId wallet = world.userWallet(MoneyWorld.TENANT, owner).accountId();
        world.paidTopUp(owner, wallet, 5_000);
        long before = available(wallet);

        world.wallet.setWithdrawalMinAmountMinor(() -> 0);
        assertThatCode(() -> world.wallet.requestWithdrawal(MoneyWorld.TENANT, wallet, MoneyWorld.cny(1),
                world.nextKey("withdraw"), operator, "trace-no-limit")).doesNotThrowAnyException();
        assertThat(available(wallet)).as("0=不限制时应正常冻结").isLessThan(before);
    }
}
