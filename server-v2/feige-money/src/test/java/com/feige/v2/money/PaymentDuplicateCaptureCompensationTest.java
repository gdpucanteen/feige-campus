package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.MERCHANT;
import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static org.assertj.core.api.Assertions.assertThat;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.port.DurableJobPort;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.money.support.MoneyWorld;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 同一支付订单的第二笔渠道收款（不同渠道交易号）：
 *
 * <p>旧实现抛 {@code CONFLICT}（HTTP 500）：渠道按 5xx 无限重投，重复扣款既没有补偿工单、
 * 也没有原路退款任务——一笔真实的资金差异只存在于渠道账单里，且每次重投都在放大日志噪音。
 * 新行为：走与"关单后晚付"同一条补偿通道（补偿工单 + {@code CHANNEL_REFUND_LATE_PAYMENT}），
 * 对同一回调重放幂等吸收，对本地已入账的第一笔不做任何改动。
 */
@DisplayName("重复收款补偿：第二笔渠道交易号不再只抛 500")
class PaymentDuplicateCaptureCompensationTest {

    private static final PublicId BUYER = PublicId.random();

    private final MoneyWorld world = new MoneyWorld();

    @Test
    @DisplayName("第二笔不同渠道交易号的 PAID 回调 → 补偿工单 + 原路退款任务，订单保持首笔的 PAID")
    void secondCaptureRaisesCompensationInsteadOfThrowing() {
        PaymentOrder paid = paidTopUp();
        long walletBalanceBefore = world.available(paid.walletAccountId()).minor();

        PaymentApplicationService.CallbackResult result = world.payments.handleCallback(
                world.callback(world.payments.requireOrder(paid.orderId()), "CH-TX-SECOND",
                        PaymentGatewayPort.ChannelPayOutcome.PAID, paid.amount(), MERCHANT, true));

        assertThat(result.status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.COMPENSATED);
        assertThat(result.compensationCaseId()).isNotNull();
        assertThat(world.payments.requireOrder(paid.orderId()).state()).as("本地资金事实只认第一笔")
                .isEqualTo(PaymentState.PAID);
        assertThat(world.available(paid.walletAccountId()).minor()).as("不得重复入账").isEqualTo(walletBalanceBefore);
        assertThat(world.caseStore.all()).hasSize(1);
        assertThat(world.jobs.countOf(DurableJobPort.Kind.CHANNEL_REFUND_LATE_PAYMENT))
                .as("第二笔必须排原路退款任务").isEqualTo(1);
    }

    @Test
    @DisplayName("同一第二笔回调重放：Inbox 判重吸收，工单与退款任务都不重复")
    void replayingSecondCaptureIsIdempotent() {
        PaymentOrder paid = paidTopUp();
        PaymentGatewayPort.ChannelCallback second = world.callback(world.payments.requireOrder(paid.orderId()),
                "CH-TX-SECOND", PaymentGatewayPort.ChannelPayOutcome.PAID, paid.amount(), MERCHANT, true);

        world.payments.handleCallback(second);
        PaymentApplicationService.CallbackResult replay = world.payments.handleCallback(second);

        assertThat(replay.status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.DUPLICATE);
        assertThat(world.caseStore.all()).hasSize(1);
        assertThat(world.jobs.countOf(DurableJobPort.Kind.CHANNEL_REFUND_LATE_PAYMENT)).isEqualTo(1);
    }

    private PaymentOrder paidTopUp() {
        PublicId wallet = world.userWallet(TENANT, BUYER).accountId();
        return world.paidTopUp(BUYER, wallet, 700);
    }
}
