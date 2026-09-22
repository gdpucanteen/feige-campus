package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.support.MoneyWorld;

/**
 * 退款受理与提现申请的同键重放（W2-E2E-P0-3 配套）：
 * reserve 前的"已完成重放快路径"（无锁快照读）必须与 reserve 判重殊途同归——
 * 同一把键重复提交返回首次结果的同一个单号，不产生第二笔资金事实，账本分录数不变。
 * 真库上它还承担"不排队等占有行锁"的可用性职责（见 lock-order.md §2），那一半由
 * {@code V2ConcurrencyGuardIT} 在真 MySQL 上盯防。
 */
@DisplayName("同键重放：退款与提现申请返回首次结果")
class RefundAndWithdrawalReplayTest {

    private final MoneyWorld world = new MoneyWorld();
    private final PublicId buyer = PublicId.random();
    private final PublicId operator = PublicId.random();

    @Test
    @DisplayName("退款同键重复受理：同一退款单、replayed=true、账本分录数不变")
    void refundReplayReturnsFirstRefundWithoutNewFacts() {
        PaymentOrder order = paidOrder();
        var key = world.nextKey("refund-replay");

        var first = world.refunds.initiateRefund(new com.feige.v2.money.application.RefundApplicationService
                .InitiateRefundCommand(TENANT, order.orderId(), operator, order.payeeAccountId(),
                cny(200), "首次受理", key, null));
        long entriesAfterFirst = world.ledgerStore.entryCount();

        var second = world.refunds.initiateRefund(new com.feige.v2.money.application.RefundApplicationService
                .InitiateRefundCommand(TENANT, order.orderId(), operator, order.payeeAccountId(),
                cny(200), "首次受理", key, null));

        assertThat(second.replayed()).as("同键第二次提交是重放").isTrue();
        assertThat(second.refundId()).isEqualTo(first.refundId());
        assertThat(second.state()).isEqualTo(first.state());
        assertThat(world.refundStore.findByPaymentOrder(order.orderId()))
                .as("不得留下第二张退款单").hasSize(1);
        assertThat(world.ledgerStore.entryCount()).as("重放不产生新分录").isEqualTo(entriesAfterFirst);
    }

    @Test
    @DisplayName("提现同键重复申请：同一提现单、资金只冻结一次")
    void withdrawalReplayReturnsFirstRequestWithoutDoubleFreeze() {
        var wallet = world.userWallet(TENANT, buyer);
        world.paidTopUp(buyer, wallet.accountId(), 5_000);
        var key = world.nextKey("withdrawal-replay");

        var first = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(1_000), key, operator, "t1");
        var second = world.wallet.requestWithdrawal(TENANT, wallet.accountId(), cny(1_000), key, operator, "t1");

        assertThat(second.replayed()).as("同键第二次提交是重放").isTrue();
        assertThat(second.withdrawalId()).isEqualTo(first.withdrawalId());
        assertThat(second.state()).isEqualTo(first.state());
        assertThat(world.settlementStore.findWithdrawalsByPayerAccount(TENANT, wallet.accountId(), null, 10)
                .items()).as("不得留下第二张提现单").hasSize(1);
        assertThat(world.frozen(wallet.accountId())).as("冻结只发生一次").isEqualTo(cny(1_000));
        assertThat(world.available(wallet.accountId())).isEqualTo(cny(4_000));
    }

    private PaymentOrder paidOrder() {
        world.userWallet(TENANT, buyer);
        return world.paidTopUp(buyer, world.userWallet(TENANT, buyer).accountId(), 1_000);
    }
}
