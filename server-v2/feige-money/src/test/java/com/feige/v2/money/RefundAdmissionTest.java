package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.application.RefundApplicationService;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.money.support.MoneyWorld;

/**
 * 退款受理的入参校验（与 {@code ConcurrentRefundTest} 同一套内存端口）。
 *
 * <p>这里守的是"一个填错币种的退款请求应该长得像客户端错误"：交付层
 * {@code V2PaymentController#refund} 把 {@code body.currency()} 直接塞进 {@code Money} 交给领域，
 * 而领域第一处碰到它的是可退余额比较。判据不能等到账户校验（{@code funding.requireCurrency}）——
 * 那句排在比较之后，晚了一步。
 */
@DisplayName("退款受理入参校验")
class RefundAdmissionTest {

    private final MoneyWorld world = new MoneyWorld();
    private final PublicId buyer = PublicId.random();
    private final PublicId operator = PublicId.random();

    @Test
    @DisplayName("外币退款按非法请求拒绝，且不留下退款单")
    void foreignCurrencyRefundIsRejectedAsInvalidRequest() {
        PaymentOrder order = paidOrder();
        PublicId funding = order.payeeAccountId();

        assertThatThrownBy(() -> world.refunds.initiateRefund(new RefundApplicationService.InitiateRefundCommand(
                TENANT, order.orderId(), operator, funding, Money.ofMinor(200L, "USD"), "币种填错",
                world.nextKey("refund-usd"), null)))
                .isInstanceOfSatisfying(V2Exception.class, ex -> assertThat(ex.errorCode())
                        .as("必须是带码的领域拒绝，而不是 Money 比较抛出的 IllegalArgumentException")
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));

        assertThat(world.refundStore.findByPaymentOrder(order.orderId()))
                .as("被拒的退款不得留下退款单").isEmpty();

        // 同币种同金额仍然受理：本用例没有把闸门收紧到"任何退款都不许过"。
        RefundApplicationService.RefundResult accepted = world.refunds.initiateRefund(
                new RefundApplicationService.InitiateRefundCommand(TENANT, order.orderId(), operator, funding,
                        cny(200), "本币退款", world.nextKey("refund-cny"), null));
        assertThat(accepted.refundId()).isNotNull();
        assertThat(world.refundStore.findByPaymentOrder(order.orderId())).hasSize(1);
    }

    @Test
    @DisplayName("担保型支付不得走公开退款（SEC-P0-1：卖家已放款后从担保池再退一次）")
    void escrowBackedPaymentCannotBeRefundedPublicly() {
        PublicId wallet = world.userWallet(TENANT, buyer).accountId();
        PaymentOrder escrowPaid = world.escrowOrder(buyer, wallet, 1_000);
        world.confirmPaid(escrowPaid);

        var key = world.nextKey("refund-escrow");
        assertCodeIs(() -> world.refunds.initiateRefundForOwner(new RefundApplicationService.InitiateRefundCommand(
                TENANT, escrowPaid.orderId(), buyer, null, cny(1_000), "担保单公开退款", key, null)),
                ErrorCode.PAYMENT_STATE_TRANSITION_DENIED);

        assertThat(world.refundStore.findByPaymentOrder(escrowPaid.orderId()))
                .as("被拒的公开退款不得留下任何退款事实").isEmpty();
    }

    @Test
    @DisplayName("资金落在池化平台科目（VIP 负债户）时，付款人也不得公开自助退款")
    void pooledPlatformAccountCannotBeRefundedByOwner() {
        PublicId wallet = world.userWallet(TENANT, buyer).accountId();
        var vipPool = world.platformAccount(TENANT,
                com.feige.v2.money.domain.ledger.LedgerAccountType.VIP_LIABILITY,
                com.feige.v2.money.domain.ledger.AccountNature.LIABILITY);
        PaymentOrder vipPaid = world.createOrder(buyer, wallet, vipPool.accountId(), 1_000);
        world.confirmPaid(vipPaid);

        assertCodeIs(() -> world.refunds.initiateRefundForOwner(new RefundApplicationService.InitiateRefundCommand(
                TENANT, vipPaid.orderId(), buyer, null, cny(1_000), "会员费自助退款", world.nextKey("refund-vip"), null)),
                ErrorCode.PAYMENT_STATE_TRANSITION_DENIED);

        assertThat(world.refundStore.findByPaymentOrder(vipPaid.orderId()))
                .as("池化科目的公开退款不得落任何退款事实").isEmpty();
    }

    @Test
    @DisplayName("超额退款仍按 REFUND_EXCEEDS_PAID 拒绝（币种对齐没有把它变成泛化 400）")
    void overdrawnRefundStillReportsTheMoneyRule() {
        PaymentOrder order = paidOrder();
        assertCodeIs(() -> world.refunds.initiateRefund(new RefundApplicationService.InitiateRefundCommand(
                TENANT, order.orderId(), operator, order.payeeAccountId(), cny(1_001L), "超额",
                world.nextKey("refund-over"), null)), ErrorCode.REFUND_EXCEEDS_PAID);
    }

    private PaymentOrder paidOrder() {
        world.userWallet(TENANT, buyer);
        return world.paidTopUp(buyer, world.userWallet(TENANT, buyer).accountId(), 1_000);
    }

    @Test
    @DisplayName("在途退款未终态前，同单换幂等键再次发起被拒绝（防双倍出金）")
    void secondRefundWhileOneInFlightIsRejected() {
        // 两笔充值进同一个租户商户共享受付账户：旧实现下第二笔全额退款的额度校验
        // 只看"已确认退款"，在途的第一笔不占额度，且共享受付账户余额充足，
        // 两笔 reserve 都能落账 → 两张退款单都提交渠道 → 一笔 1000 的订单被退 2000。
        paidOrder();
        PaymentOrder order = paidOrder();

        var firstKey = world.nextKey("refund-1");
        RefundApplicationService.RefundResult first = world.refunds.initiateRefund(
                new RefundApplicationService.InitiateRefundCommand(TENANT, order.orderId(), operator,
                        order.payeeAccountId(), cny(1_000), "第一笔全额", firstKey, null));
        assertThat(first.replayed()).as("首笔应为新受理").isFalse();

        // 换一把幂等键的同额退款：必须被在途闸门拒绝，而不是当成新受理。
        assertCodeIs(() -> world.refunds.initiateRefund(new RefundApplicationService.InitiateRefundCommand(
                TENANT, order.orderId(), operator, order.payeeAccountId(), cny(1_000), "第二笔全额",
                world.nextKey("refund-2"), null)), ErrorCode.PAYMENT_STATE_TRANSITION_DENIED);

        // 换金额也不行：在途闸门只认"订单是否已有在途退款"，与金额无关。
        assertCodeIs(() -> world.refunds.initiateRefund(new RefundApplicationService.InitiateRefundCommand(
                TENANT, order.orderId(), operator, order.payeeAccountId(), cny(100), "小额试一把",
                world.nextKey("refund-3"), null)), ErrorCode.PAYMENT_STATE_TRANSITION_DENIED);

        assertThat(world.refundStore.findByPaymentOrder(order.orderId())).as("只留下第一笔").hasSize(1);

        // 同一把幂等键的重放不受闸门影响：仍返回第一笔的受理结果。
        RefundApplicationService.RefundResult replay = world.refunds.initiateRefund(
                new RefundApplicationService.InitiateRefundCommand(TENANT, order.orderId(), operator,
                        order.payeeAccountId(), cny(1_000), "第一笔全额", firstKey, null));
        assertThat(replay.replayed()).as("同键重放走幂等快路径").isTrue();
        assertThat(world.refundStore.findByPaymentOrder(order.orderId())).hasSize(1);
    }

    @Test
    @DisplayName("FAILED 退款未红冲释放时资金仍挂待退科目：同单新退款必须被在途闸门拒绝（D-FA-010）")
    void failedRefundWithReservedFundsBlocksNewRefund() {
        paidOrder();
        PaymentOrder order = paidOrder();

        // 渠道脚本化失败：首笔退款走到 FAILED（预算内，自动重试已排）。
        world.gateway.refundAnswersWith(PaymentGatewayPort.ChannelRefundOutcome.FAILED);
        RefundApplicationService.RefundResult first = world.refunds.initiateRefund(
                new RefundApplicationService.InitiateRefundCommand(TENANT, order.orderId(), operator,
                        order.payeeAccountId(), cny(1_000), "首笔将失败", world.nextKey("refund-f1"), null));
        world.refunds.submitToChannel(first.refundId());
        assertThat(world.refundStore.findByPaymentOrder(order.orderId()).get(0).state())
                .isEqualTo(com.feige.v2.money.domain.payment.RefundState.FAILED);

        // 旧实现里 FAILED 不算在途：换新键的同额退款会再次 reserve 并提交渠道——
        // 而首笔的 1000 仍挂在待退科目，红冲或重试成功后同一订单被退两笔。
        assertCodeIs(() -> world.refunds.initiateRefund(new RefundApplicationService.InitiateRefundCommand(
                TENANT, order.orderId(), operator, order.payeeAccountId(), cny(1_000), "趁失败再退一笔",
                world.nextKey("refund-f2"), null)), ErrorCode.PAYMENT_STATE_TRANSITION_DENIED);
        assertCodeIs(() -> world.refunds.initiateRefund(new RefundApplicationService.InitiateRefundCommand(
                TENANT, order.orderId(), operator, order.payeeAccountId(), cny(100), "小额也不行",
                world.nextKey("refund-f3"), null)), ErrorCode.PAYMENT_STATE_TRANSITION_DENIED);

        assertThat(world.refundStore.findByPaymentOrder(order.orderId())).as("只留下失败的首笔").hasSize(1);
    }

    @Test
    @DisplayName("FAILED 退款经人工红冲释放后资金已回来源账户：同单新退款放行（闸门不误伤）")
    void releasedFailedRefundAllowsNewRefund() {
        paidOrder();
        PaymentOrder order = paidOrder();

        world.gateway.refundAnswersWith(PaymentGatewayPort.ChannelRefundOutcome.FAILED);
        RefundApplicationService.RefundResult first = world.refunds.initiateRefund(
                new RefundApplicationService.InitiateRefundCommand(TENANT, order.orderId(), operator,
                        order.payeeAccountId(), cny(1_000), "首笔将失败", world.nextKey("refund-r1"), null));
        // 退满自动重试预算（defaults=3）：confirmFailure 开补偿工单，退款单升级 underCompensation。
        for (int attempt = 0; attempt < 3; attempt++) {
            world.refunds.submitToChannel(first.refundId());
        }
        world.refunds.releaseReservation(first.refundId(), operator, "人工判定不再退");

        // 红冲后资金已回来源账户、可退额度全额恢复：新退款必须放行。
        RefundApplicationService.RefundResult second = world.refunds.initiateRefund(
                new RefundApplicationService.InitiateRefundCommand(TENANT, order.orderId(), operator,
                        order.payeeAccountId(), cny(1_000), "重新发起", world.nextKey("refund-r2"), null));
        assertThat(second.refundId()).as("已释放的失败退款不得永久封死订单的退款通道").isNotNull();
    }

    private static void assertCodeIs(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode expected) {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).as("错误码：%s", thrown.getMessage()).isEqualTo(expected);
    }
}
