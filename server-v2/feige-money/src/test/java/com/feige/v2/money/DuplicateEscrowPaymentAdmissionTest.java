package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.support.MoneyWorld;

/**
 * 担保型业务（SECONDHAND/ERRAND）的重复支付受理闸（fullaudit-20261006 D-FA-012）：
 * 此前同一业务订单可以并存多张支付单——双双被支付后第二笔 capture 静默滞留担保池
 * （消费侧丢弃分支无事件无工单，对账按单笔自洽），放款/退款只按第一笔走，
 * 多收的钱永远无人认领。同一 bizId 名下存在未终结支付单即拒绝新受理。
 */
class DuplicateEscrowPaymentAdmissionTest {

    private final MoneyWorld world = new MoneyWorld();
    private final PublicId buyer = PublicId.random();
    private final PublicId bizOrder = PublicId.random();

    private PaymentApplicationService.CreatePaymentCommand command(IdempotencyKey key) {
        var wallet = world.userWallet(TENANT, buyer);
        return new PaymentApplicationService.CreatePaymentCommand(TENANT, buyer, wallet.accountId(),
                world.escrow(TENANT).accountId(), MoneyWorld.MERCHANT, PaymentChannel.WECHAT,
                Money.ofCnyMinor(5_000L), "SECONDHAND", bizOrder, key, "trace-dup");
    }

    @Test
    @DisplayName("同业务订单已有进行中支付单：换新幂等键再受理被拒，且不毒化新键")
    void liveEscrowPaymentBlocksDuplicateCreation() {
        var first = world.payments.createPayment(command(world.nextKey("pay-1")));
        assertThat(first.replayed()).isFalse();

        assertDenied(() -> world.payments.createPayment(command(world.nextKey("pay-2"))));

        // 被拒的新键可以复用（幂等占有已放弃）：旧单终态后同键重试必须能走通。
        world.time.advance(Duration.ofMinutes(31));
        world.payments.closeExpiredPayment(first.paymentOrderId());
        var retry = world.payments.createPayment(command(world.nextKey("pay-2")));
        assertThat(retry.replayed()).as("新单新受理").isFalse();
    }

    @Test
    @DisplayName("旧单到达终态（关单）后：同业务订单的新支付放行，不永久封死")
    void closedPriorPaymentAllowsNewCreation() {
        var first = world.payments.createPayment(command(world.nextKey("pay-1")));
        world.time.advance(Duration.ofMinutes(31));
        world.payments.closeExpiredPayment(first.paymentOrderId());

        var second = world.payments.createPayment(command(world.nextKey("pay-2")));

        assertThat(second.replayed()).isFalse();
        assertThat(second.paymentOrderId()).isNotEqualTo(first.paymentOrderId());
    }

    @Test
    @DisplayName("同键重放不受闸门影响：闸门排在幂等快路径之后，首键重放仍返回原单")
    void sameKeyReplayBypassesGate() {
        var key = world.nextKey("pay-1");
        var first = world.payments.createPayment(command(key));

        var replay = world.payments.createPayment(command(key));

        assertThat(replay.replayed()).isTrue();
        assertThat(replay.paymentOrderId()).isEqualTo(first.paymentOrderId());
    }

    @Test
    void schoolDecisionPrecedesAllPaymentFactsAndDoesNotSuppressExistingCallbacks() {
        var actor = com.feige.v2.contracts.tenant.ActiveTenant.of(TENANT, buyer);
        var first = world.payments.createPayment(command(world.nextKey("accepted")));
        var order = world.payments.requireOrder(first.paymentOrderId());
        world.payments.invokeChannelCreate(order.orderId());
        int jobs = world.jobs.all().size();
        var expected = java.util.Map.of("SECONDHAND", "secondhand.order.pay", "ERRAND", "errand.order.pay",
                "VIP", "secondhand.membership.purchase");
        for (var type : expected.entrySet()) {
            world.payments.setActionDecisions(request -> {
                assertThat(request.actor()).isEqualTo(actor);
                assertThat(request.objectId()).isEqualTo(bizOrder);
                assertThat(request.action().key).isEqualTo(type.getValue());
                throw ErrorCode.ACCESS_DENIED.of("closed by school");
            });
            var base = command(world.nextKey("denied"));
            var denied = new PaymentApplicationService.CreatePaymentCommand(TENANT, buyer, base.walletAccountId(),
                    base.payeeAccountId(), base.merchantId(), base.channel(), base.amount(), type.getKey(),
                    bizOrder, base.idempotencyKey(), base.traceId(), null, actor);
            assertThat(catchThrowable(() -> world.payments.createPayment(denied)))
                    .isInstanceOf(V2Exception.class).hasMessageContaining("closed by school");
        }
        assertThat(world.orderStore.all()).hasSize(1);
        assertThat(world.ledgerStore.entryCount()).isZero();
        assertThat(world.jobs.all()).hasSize(jobs);
        assertThat(world.confirmPaid(order).status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.PAID);
        int captured = world.ledgerStore.entryCount();
        assertThat(captured).isPositive();
        assertThat(world.confirmPaid(order).status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.DUPLICATE);
        assertThat(world.ledgerStore.entryCount()).isEqualTo(captured);
    }

    private static void assertDenied(Runnable call) {
        Throwable thrown = catchThrowable(call::run);
        assertThat(thrown).isInstanceOf(V2Exception.class);
        assertThat(((V2Exception) thrown).errorCode()).as("错误码：%s", thrown.getMessage())
                .isEqualTo(ErrorCode.PAYMENT_STATE_TRANSITION_DENIED);
    }
}
