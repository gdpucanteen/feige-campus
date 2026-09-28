package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.MERCHANT;
import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.domain.payment.CallbackInbox;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.domain.reconciliation.CompensationCase;
import com.feige.v2.money.domain.reconciliation.CompensationKind;
import com.feige.v2.money.port.DurableJobPort;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.money.support.MoneyWorld;

/**
 * 回调重放与伪造测试：同一回调多次投递只产生一次 PAID 事实与一次事件，
 * 伪造签名/商户号不符/金额不符分别被拒，渠道收款但本地已关单只能进补偿。
 */
@DisplayName("渠道回调重放")
class CallbackReplayTest {

    private final MoneyWorld world = new MoneyWorld();
    private final PublicId buyer = PublicId.random();

    @Test
    @DisplayName("同一回调重复投递 5 次：只落一次 PAID 事实、只发一次事件")
    void repeatedCallbackProducesOnePaidFactAndOneEvent() {
        PaymentOrder order = authorizedTopUp(1_200);
        PaymentGatewayPort.ChannelCallback callback = paidCallbackOf(order);

        List<PaymentApplicationService.CallbackResult> results = new ArrayList<>();
        for (int index = 0; index < 5; index++) {
            results.add(world.payments.handleCallback(callback));
        }

        assertThat(results.get(0).status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.PAID);
        assertThat(results.subList(1, results.size())).allSatisfy(result ->
                assertThat(result.status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.DUPLICATE));
        assertThat(world.available(order.walletAccountId())).isEqualTo(cny(1_200));
        assertThat(world.ledgerStore.entries())
                .filteredOn(entry -> entry.sourceType() == LedgerSourceType.TOP_UP).hasSize(1);
        assertThat(world.ledgerStore.findByBusinessEvent(order.captureBusinessEventId())).hasSize(2);
        assertThat(world.events.of(EventKind.PAYMENT_SUCCEEDED)).hasSize(1);
        // 同一 (渠道, 交易号, 报文摘要) 在收件箱里只有一条记录，且已判定为 ACCEPTED。
        assertThat(world.inboxStore.all()).hasSize(1);
        assertThat(world.inboxStore.all().get(0).disposition()).isEqualTo(CallbackInbox.Disposition.ACCEPTED);
        // 渠道下单也只发生一次：重放不会重新外呼。
        assertThat(world.gateway.createCalls()).isEqualTo(1);
    }

    @Test
    @DisplayName("伪造签名的回调被拒绝且不产生任何资金事实")
    void forgedSignatureIsRejected() {
        PaymentOrder order = authorizedTopUp(1_200);
        PaymentGatewayPort.ChannelCallback forged = world.callback(order, order.channelTransactionId(),
                PaymentGatewayPort.ChannelPayOutcome.PAID, order.amount(), MERCHANT, false);

        assertErrorCode(forged, ErrorCode.PAYMENT_CALLBACK_SIGNATURE_INVALID);
        assertThat(world.payments.requireOrder(order.orderId()).state()).isEqualTo(PaymentState.AUTHORIZED);
        assertThat(world.available(order.walletAccountId())).isEqualTo(cny(0));
        assertThat(world.ledgerStore.entryCount()).isZero();
        assertThat(world.events.of(EventKind.PAYMENT_SUCCEEDED)).isEmpty();
        assertThat(world.inboxStore.all().get(0).disposition()).isEqualTo(CallbackInbox.Disposition.REJECTED);
        assertThat(world.auditTrail.contains("PAYMENT_CALLBACK_REJECTED")).isTrue();
    }

    @Test
    @DisplayName("商户号不符的回调被拒绝")
    void merchantMismatchIsRejected() {
        PaymentOrder order = authorizedTopUp(1_200);
        PaymentGatewayPort.ChannelCallback otherMerchant = world.callback(order, order.channelTransactionId(),
                PaymentGatewayPort.ChannelPayOutcome.PAID, order.amount(), "MCH-ATTACKER", true);

        assertErrorCode(otherMerchant, ErrorCode.PAYMENT_CALLBACK_MERCHANT_MISMATCH);
        assertThat(world.payments.requireOrder(order.orderId()).state()).isEqualTo(PaymentState.AUTHORIZED);
        assertThat(world.ledgerStore.entryCount()).isZero();
    }

    @Test
    @DisplayName("金额不符的回调被拒绝：渠道多说一分钱都不落账")
    void amountMismatchIsRejected() {
        PaymentOrder order = authorizedTopUp(1_200);
        PaymentGatewayPort.ChannelCallback inflated = world.callback(order, order.channelTransactionId(),
                PaymentGatewayPort.ChannelPayOutcome.PAID, cny(1_201), MERCHANT, true);

        assertErrorCode(inflated, ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH);
        assertThat(world.available(order.walletAccountId())).isEqualTo(cny(0));
        assertThat(world.ledgerStore.entryCount()).isZero();
    }

    @Test
    @DisplayName("找不到本地订单的回调被拒绝")
    void unknownOrderCallbackIsRejected() {
        PaymentOrder order = authorizedTopUp(1_200);
        PaymentGatewayPort.ChannelCallback stranger = new PaymentGatewayPort.ChannelCallback(TENANT,
                PublicId.random(), order.channel(), "CH-TX-UNKNOWN", MERCHANT, order.amount(),
                PaymentGatewayPort.ChannelPayOutcome.PAID, world.time.now(), "notify-x", "digest-x", "raw",
                com.feige.v2.money.support.FakePaymentGateway.VALID_SIGNATURE);

        assertThatThrownBy(() -> world.payments.handleCallback(stranger))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.PAYMENT_CALLBACK_UNKNOWN_ORDER);
        assertThat(world.ledgerStore.entryCount()).isZero();
    }

    @Test
    @DisplayName("渠道收款但本地已关单：进补偿工单并排队原路退款，不改本地状态")
    void paidAfterCloseGoesToCompensation() {
        PaymentOrder order = authorizedTopUp(2_500);
        world.time.advance(Duration.ofMinutes(31));
        PaymentApplicationService.CallbackResult closed = world.payments.closeExpiredPayment(order.orderId());
        assertThat(closed.status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.CLOSED);
        assertThat(world.ledgerStore.entryCount()).isZero();

        PaymentApplicationService.CallbackResult compensated = world.payments.handleCallback(paidCallbackOf(order));

        assertThat(compensated.status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.COMPENSATED);
        assertThat(compensated.compensationCaseId()).isNotNull();
        assertThat(world.payments.requireOrder(order.orderId()).state()).isEqualTo(PaymentState.CLOSED);
        assertThat(world.available(order.walletAccountId())).isEqualTo(cny(0));
        assertThat(world.ledgerStore.entryCount()).isZero();
        List<CompensationCase> cases = world.caseStore.findBySubject(CompensationKind.LATE_CALLBACK_AFTER_CLOSE,
                order.orderId());
        assertThat(cases).hasSize(1);
        assertThat(world.jobs.countOf(DurableJobPort.Kind.CHANNEL_REFUND_LATE_PAYMENT)).isEqualTo(1L);
        assertThat(world.events.of(EventKind.LEDGER_COMPENSATION_REQUIRED)).hasSize(1);
        assertThat(world.inboxStore.all().get(0).disposition())
                .isEqualTo(CallbackInbox.Disposition.COMPENSATED);

        // 同一回调再投一次：收件箱已判定，既不再开工单也不再发事件。
        PaymentApplicationService.CallbackResult replay = world.payments.handleCallback(paidCallbackOf(order));
        assertThat(replay.status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.DUPLICATE);
        assertThat(world.caseStore.all()).hasSize(1);
        assertThat(world.events.of(EventKind.LEDGER_COMPENSATION_REQUIRED)).hasSize(1);
    }

    @Test
    @DisplayName("回调丢失时主动查询渠道：走同一条落账路径，事后回调只是重放")
    void queryPathClosesTheGapAndLaterCallbackIsReplay() {
        PaymentOrder order = authorizedTopUp(800);
        world.gateway.answerWith(PaymentGatewayPort.ChannelPayOutcome.PAID);

        PaymentApplicationService.CallbackResult byQuery = world.payments.confirmPaymentFromQuery(order.orderId());

        assertThat(byQuery.status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.PAID);
        assertThat(world.available(order.walletAccountId())).isEqualTo(cny(800));
        assertThat(world.events.of(EventKind.PAYMENT_SUCCEEDED)).hasSize(1);

        PaymentApplicationService.CallbackResult late = world.payments.handleCallback(paidCallbackOf(order));
        assertThat(late.status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.DUPLICATE);
        assertThat(world.available(order.walletAccountId())).isEqualTo(cny(800));
        assertThat(world.events.of(EventKind.PAYMENT_SUCCEEDED)).hasSize(1);
    }

    @Test
    @DisplayName("渠道确认失败的回调只置 FAILED，不留资金事实")
    void outOfOrderFailureAfterPaidDoesNotReverseOrPostAgain() {
        PaymentOrder order = authorizedTopUp(1_200);
        PaymentApplicationService.CallbackResult paid = world.payments.handleCallback(paidCallbackOf(order));

        assertThat(paid.status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.PAID);
        assertThat(world.payments.requireOrder(order.orderId()).state()).isEqualTo(PaymentState.PAID);
        assertThat(world.available(order.walletAccountId())).isEqualTo(cny(1_200));
        assertThat(world.ledgerStore.entries())
                .filteredOn(entry -> entry.sourceType() == LedgerSourceType.TOP_UP).hasSize(1);

        PaymentOrder latest = world.payments.requireOrder(order.orderId());
        PaymentGatewayPort.ChannelCallback staleFailure = world.callback(latest, latest.channelTransactionId(),
                PaymentGatewayPort.ChannelPayOutcome.FAILED, latest.amount(), MERCHANT, true);

        PaymentApplicationService.CallbackResult outOfOrder = world.payments.handleCallback(staleFailure);

        assertThat(outOfOrder.status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.COMPENSATED);
        assertThat(world.payments.requireOrder(order.orderId()).state()).isEqualTo(PaymentState.PAID);
        assertThat(world.available(order.walletAccountId())).isEqualTo(cny(1_200));
        assertThat(world.ledgerStore.entries())
                .filteredOn(entry -> entry.sourceType() == LedgerSourceType.TOP_UP).hasSize(1);
        assertThat(world.events.of(EventKind.PAYMENT_SUCCEEDED)).hasSize(1);
        assertThat(world.caseStore.findBySubject(CompensationKind.GATEWAY_RESULT_UNKNOWN,
                order.orderId())).hasSize(1);
        assertThat(world.inboxStore.all()).hasSize(2);
        assertThat(world.inboxStore.all().get(1).disposition())
                .isEqualTo(CallbackInbox.Disposition.COMPENSATED);
    }

    @Test
    void failedCallbackKeepsLedgerEmpty() {
        PaymentOrder order = authorizedTopUp(900);
        PaymentGatewayPort.ChannelCallback failed = world.callback(order, order.channelTransactionId(),
                PaymentGatewayPort.ChannelPayOutcome.FAILED, order.amount(), MERCHANT, true);

        PaymentApplicationService.CallbackResult result = world.payments.handleCallback(failed);

        assertThat(result.status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.FAILED);
        assertThat(world.payments.requireOrder(order.orderId()).state()).isEqualTo(PaymentState.FAILED);
        assertThat(world.ledgerStore.entryCount()).isZero();
        assertThat(world.events.of(EventKind.PAYMENT_FAILED)).hasSize(1);
    }

    private PaymentOrder authorizedTopUp(long cents) {
        PublicId wallet = world.userWallet(TENANT, buyer).accountId();
        PaymentOrder created = world.topUpOrder(buyer, wallet, cents);
        world.payments.invokeChannelCreate(created.orderId());
        return world.payments.requireOrder(created.orderId());
    }

    private PaymentGatewayPort.ChannelCallback paidCallbackOf(PaymentOrder order) {
        PaymentOrder latest = world.payments.requireOrder(order.orderId());
        return world.callback(latest, latest.channelTransactionId() == null
                ? "CH-TX-UNAUTH-" + latest.orderId() : latest.channelTransactionId(),
                PaymentGatewayPort.ChannelPayOutcome.PAID, latest.amount(), MERCHANT, true);
    }

    private void assertErrorCode(PaymentGatewayPort.ChannelCallback callback, ErrorCode expected) {
        assertThatThrownBy(() -> world.payments.handleCallback(callback))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(expected);
    }
}
