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
 * 提现总开关（forum_setting {@code money.withdrawalEnabled}，fail-closed）真实生效与资金安全核验：
 * 改配置 → 关闭时 requestWithdrawal 在冻结分录/登记结算单/幂等占有之前如实拒绝，
 * <b>不冻结资金、不产生任何账变或结算记录</b>；重新开启后正常冻结出款。
 */
@DisplayName("money.withdrawalEnabled 开关 fail-closed 真实控制提现")
class FeatureSwitchWithdrawalTest {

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
    @DisplayName("0=拒绝提现且不冻结/不产生结算单；1=正常冻结出款")
    void withdrawalToggleIsFailClosed() {
        PublicId wallet = world.userWallet(MoneyWorld.TENANT, owner).accountId();
        world.paidTopUp(owner, wallet, 5_000);
        long before = available(wallet);
        int settlementsBefore = settlementCount();

        // 关闭提现 → 如实拒绝
        world.wallet.setWithdrawalEnabled(() -> false);
        assertThatThrownBy(() -> world.wallet.requestWithdrawal(MoneyWorld.TENANT, wallet, MoneyWorld.cny(1_000),
                world.nextKey("withdraw"), operator, "trace-off"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);

        // fail-closed 资金安全：可用余额不变、没有新增冻结分录、没有新增结算单
        assertThat(available(wallet)).as("关闭态不得冻结资金").isEqualTo(before);
        assertThat(settlementCount()).as("关闭态不得产生结算单").isEqualTo(settlementsBefore);

        // 重新开启 → 正常冻结（可用余额减少）
        world.wallet.setWithdrawalEnabled(() -> true);
        assertThatCode(() -> world.wallet.requestWithdrawal(MoneyWorld.TENANT, wallet, MoneyWorld.cny(1_000),
                world.nextKey("withdraw"), operator, "trace-on")).doesNotThrowAnyException();
        assertThat(available(wallet)).as("开启态提现后可用余额应被冻结减少").isLessThan(before);
    }
}
