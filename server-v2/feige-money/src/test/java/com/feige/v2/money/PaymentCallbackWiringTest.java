package com.feige.v2.money;

import static com.feige.v2.money.support.MoneyWorld.MERCHANT;
import static com.feige.v2.money.support.MoneyWorld.TENANT;
import static com.feige.v2.money.support.MoneyWorld.cny;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.PaymentCallbackApplicationService;
import com.feige.v2.money.domain.ledger.LedgerSourceType;
import com.feige.v2.money.domain.payment.CallbackInbox;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.PaymentGatewayPort;
import com.feige.v2.money.support.MoneyWorld;

/**
 * 供应商回调接线（契约 {@code POST /api/v2/callbacks/wechat/pay} 的应用层组合）：
 * 验签端口拒绝 → 连收件箱都不进；验签通过 → 复用 {@code PaymentApplicationService} 的
 * 收件箱/金额校验/状态机/幂等入账/事件发布，且重复通知只落一次账、发一次事件。
 *
 * <p>本测只验证“接线”新增的语义；资金状态机本身的分支由 {@code CallbackReplayTest} 把住。
 * 渠道协议（RSA/AES-GCM/报文解析）在 infrastructure 的验签适配器测试里用真密钥验证。
 */
@DisplayName("微信回调接线")
class PaymentCallbackWiringTest {

    private static final String PINNED_SERIAL = "SERIAL-WECHAT-1";
    private static final PublicId BUYER = PublicId.random();

    private final MoneyWorld world = new MoneyWorld();
    private final VerifiedFactGateway gatewayStub = new VerifiedFactGateway();
    private final ScriptedCallbackVerifier verifier = new ScriptedCallbackVerifier();
    private PaymentCallbackApplicationService callbacks;

    @BeforeEach
    void wire() {
        // 与 world.payments 共享全部仓储：订单创建/渠道下单走 world 的既有链路，
        // 回调承接走被测组合，两边看到的是同一份事实。
        PaymentApplicationService callbackPayments = new PaymentApplicationService(world.orderStore,
                world.inboxStore, world.caseStore, world.idempotencyStore, world.ledger, gatewayStub,
                world.events, world.jobs, world.auditTrail, world.policy, world.merchantRouting, world.unitOfWork, world.time, world.ids);
        callbacks = new PaymentCallbackApplicationService(verifier, callbackPayments, Map.of(MERCHANT, TENANT));
    }

    @Test
    @DisplayName("验签通过的 PAID 通知：入账、发 PAYMENT_SUCCEEDED，网关口收到已验签序列号")
    void verifiedCallbackConfirmsPaymentAndPublishesEvent() {
        PaymentOrder order = authorizedTopUp(1_200);
        verifier.script(order.orderId().value(), cny(1_200), PaymentGatewayPort.ChannelPayOutcome.PAID);

        PaymentApplicationService.CallbackResult result =
                callbacks.handlePayNotification(notificationOf(order));

        assertThat(result.status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.PAID);
        assertThat(world.payments.requireOrder(order.orderId()).state()).isEqualTo(PaymentState.PAID);
        assertThat(world.available(order.walletAccountId())).isEqualTo(cny(1_200));
        assertThat(world.events.of(EventKind.PAYMENT_SUCCEEDED)).hasSize(1);
        assertThat(world.inboxStore.all()).hasSize(1);
        assertThat(world.inboxStore.all().get(0).disposition()).isEqualTo(CallbackInbox.Disposition.ACCEPTED);
        assertThat(gatewayStub.verifyCalls).as("网关口只做已验签事实的确认").isEqualTo(1);
        assertThat(gatewayStub.lastSignature).isEqualTo(PINNED_SERIAL);
    }

    @Test
    @DisplayName("验签失败的报文在收件箱之前就被拒：不落任何事实，也不进入网关口")
    void forgedSignatureIsRejectedBeforeAnyFunding() {
        PaymentOrder order = authorizedTopUp(1_200);
        verifier.script(order.orderId().value(), order.amount(), PaymentGatewayPort.ChannelPayOutcome.PAID);
        verifier.rejectAll("签名与报文不一致");

        assertThatThrownBy(() -> callbacks.handlePayNotification(notificationOf(order)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.PAYMENT_CALLBACK_SIGNATURE_INVALID);

        assertThat(world.payments.requireOrder(order.orderId()).state()).isEqualTo(PaymentState.AUTHORIZED);
        assertThat(world.available(order.walletAccountId())).isEqualTo(cny(0));
        assertThat(world.ledgerStore.entryCount()).isZero();
        assertThat(world.events.of(EventKind.PAYMENT_SUCCEEDED)).isEmpty();
        assertThat(world.inboxStore.all()).as("未验签报文无法归属租户，收件箱不收").isEmpty();
        assertThat(gatewayStub.verifyCalls).isZero();
    }

    @Test
    @DisplayName("支付回调观测指标：收到、验签失败与租户不匹配分别计数")
    void callbackMetricsTrackBoundaryOutcomes() {
        CountingMetrics metrics = new CountingMetrics();
        PaymentOrder order = authorizedTopUp(1_200);
        verifier.script(order.orderId().value(), order.amount(), PaymentGatewayPort.ChannelPayOutcome.PAID);
        verifier.rejectAll("bad signature");
        PaymentCallbackApplicationService instrumented = new PaymentCallbackApplicationService(verifier,
                world.payments, Map.of(MERCHANT, TENANT), metrics);

        assertThatThrownBy(() -> instrumented.handlePayNotification(notificationOf(order)))
                .isInstanceOf(V2Exception.class);
        assertThat(metrics.received).isEqualTo(1);
        assertThat(metrics.signatureFailures).isEqualTo(1);

        PaymentCallbackApplicationService unknownMerchant = new PaymentCallbackApplicationService(verifier,
                world.payments, Map.of("other", MoneyWorld.OTHER_TENANT), metrics);
        verifier.acceptAll();
        assertThatThrownBy(() -> unknownMerchant.handlePayNotification(notificationOf(order)))
                .isInstanceOf(V2Exception.class);
        assertThat(metrics.tenantMismatches).isEqualTo(1);
    }

    @Test
    @DisplayName("金额不符：通知已验签且已入收件箱（REJECTED），但不产生资金事实")
    void amountMismatchIsRejectedAfterInbox() {
        PaymentOrder order = authorizedTopUp(1_200);
        verifier.script(order.orderId().value(), cny(1_201), PaymentGatewayPort.ChannelPayOutcome.PAID);

        assertThatThrownBy(() -> callbacks.handlePayNotification(notificationOf(order)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.PAYMENT_CALLBACK_AMOUNT_MISMATCH);

        assertThat(world.ledgerStore.entryCount()).isZero();
        assertThat(world.available(order.walletAccountId())).isEqualTo(cny(0));
        assertThat(world.events.of(EventKind.PAYMENT_SUCCEEDED)).isEmpty();
        assertThat(world.inboxStore.all()).hasSize(1);
        assertThat(world.inboxStore.all().get(0).disposition()).isEqualTo(CallbackInbox.Disposition.REJECTED);
    }

    @Test
    @DisplayName("同一通知重放：第二次返回 DUPLICATE，不重复入账、不重复发事件")
    void duplicateNotificationReturnsFirstResult() {
        PaymentOrder order = authorizedTopUp(1_200);
        // 两次投递同一 notificationId + 同一报文 → 同一 (渠道, 交易号, 摘要) → 收件箱判重。
        verifier.script(order.orderId().value(), cny(1_200), PaymentGatewayPort.ChannelPayOutcome.PAID);
        CallbackSignatureVerifier.RawCallback notification = notificationOf(order);

        PaymentApplicationService.CallbackResult first = callbacks.handlePayNotification(notification);
        PaymentApplicationService.CallbackResult second = callbacks.handlePayNotification(notification);

        assertThat(first.status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.PAID);
        assertThat(second.status()).isEqualTo(PaymentApplicationService.CallbackResult.Status.DUPLICATE);
        assertThat(second.receiptId()).isEqualTo(first.receiptId());
        assertThat(world.available(order.walletAccountId())).isEqualTo(cny(1_200));
        assertThat(world.ledgerStore.entries())
                .filteredOn(entry -> entry.sourceType() == LedgerSourceType.TOP_UP).hasSize(1);
        assertThat(world.events.of(EventKind.PAYMENT_SUCCEEDED)).hasSize(1);
        assertThat(world.inboxStore.all()).hasSize(1);
    }

    @Test
    @DisplayName("未登记的商户号在门口被拒：无法归属租户的报文绝不入账")
    void unregisteredMerchantIsRejectedAtTheDoor() {
        PaymentOrder order = authorizedTopUp(1_200);
        verifier.script(order.orderId().value(), cny(1_200), PaymentGatewayPort.ChannelPayOutcome.PAID);
        PaymentCallbackApplicationService strangers = new PaymentCallbackApplicationService(verifier,
                new PaymentApplicationService(world.orderStore, world.inboxStore, world.caseStore,
                        world.idempotencyStore, world.ledger, gatewayStub, world.events, world.jobs,
                        world.auditTrail, world.policy, world.merchantRouting, world.unitOfWork, world.time, world.ids),
                Map.of("MCH-SOMEONE-ELSE", MoneyWorld.OTHER_TENANT));

        assertThatThrownBy(() -> strangers.handlePayNotification(notificationOf(order)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.PAYMENT_CALLBACK_MERCHANT_MISMATCH);

        assertThat(world.ledgerStore.entryCount()).isZero();
        assertThat(world.inboxStore.all()).isEmpty();
    }

    // ------------------------------------------------------------------ 脚本与替身

    private PaymentOrder authorizedTopUp(long cents) {
        PublicId wallet = world.userWallet(TENANT, BUYER).accountId();
        PaymentOrder created = world.topUpOrder(BUYER, wallet, cents);
        world.payments.invokeChannelCreate(created.orderId());
        return world.payments.requireOrder(created.orderId());
    }

    private CallbackSignatureVerifier.RawCallback notificationOf(PaymentOrder order) {
        String body = "{\"id\":\"" + verifier.notificationId + "\",\"event_type\":\"TRANSACTION.SUCCESS\","
                + "\"resource\":{\"ciphertext\":\"kwan-see\"}}";
        return new CallbackSignatureVerifier.RawCallback(PaymentChannel.WECHAT,
                Map.of("Wechatpay-Timestamp", "1789000000", "Wechatpay-Nonce", "nonce-1",
                        "Wechatpay-Signature", "stub", "Wechatpay-Serial", PINNED_SERIAL),
                body);
    }

    /** 脚本化验签替身：模仿“验签 + 解密 + 翻译”完成后的产物，产物字段可编程。 */
    private static final class ScriptedCallbackVerifier implements CallbackSignatureVerifier {

        private String notificationId = "notify-1";
        private String failure = "签名与报文不一致";
        private boolean accept = true;
        private String outTradeNo;
        private Money paidAmount;
        private PaymentGatewayPort.ChannelPayOutcome outcome;

        void script(String outTradeNo, Money paidAmount, PaymentGatewayPort.ChannelPayOutcome outcome) {
            this.outTradeNo = outTradeNo;
            this.paidAmount = paidAmount;
            this.outcome = outcome;
        }

        void rejectAll(String failure) {
            this.accept = false;
            this.failure = failure;
        }

        void acceptAll() {
            this.accept = true;
        }

        @Override
        public Translation verify(RawCallback callback) {
            if (!accept) {
                return Translation.reject(failure);
            }
            if (callback.channel() != PaymentChannel.WECHAT) {
                return Translation.reject("渠道不属于微信验签器");
            }
            return new Translation(true, PINNED_SERIAL, null, notificationId, "digest-" + notificationId,
                    MERCHANT, outTradeNo, outTradeNo, paidAmount, outcome);
        }
    }

    private static final class CountingMetrics implements V2Metrics {
        int received;
        int signatureFailures;
        int tenantMismatches;
        int callbackSuccess;
        int callbackFailure;

        @Override public void paymentCallbackReceived(String channel) { received++; }
        @Override public void paymentCallbackSignatureFailure(String channel) { signatureFailures++; }
        @Override public void tenantMismatch() { tenantMismatches++; }
        @Override public void paymentCallbackResult(String channel, String result) {
            if ("success".equals(result)) callbackSuccess++; else callbackFailure++;
        }
        @Override public void contentRead(String surface) { }
        @Override public void contentVisibilityDenied() { }
        @Override public void cursorDecodeFailure() { }
        @Override public void ledgerImbalance() { }
        @Override public void wsDelivery(String kind, java.time.Duration latency) { }
        @Override public void wsOnlineSessions(int count) { }
        @Override public void secondhandListingPublish(String outcome) { }
        @Override public void secondhandQuotaGuardDelist(long count) { }
        @Override public void secondhandQuotaGuardFailure() { }
        @Override public void secondhandQuotaGuardTruncated() { }
        @Override public void secondhandProfileAccessed() { }
        @Override public void contentPublish(String result, boolean anonymous) { }
        @Override public void errandOrderCreate(String result) { }
        @Override public void errandSourceOrder(String sourceKind) { }
        @Override public void errandSourceDuplicateBlocked() { }
        @Override public void errandSourceCounterpartyRejected() { }
        @Override public void authLogin(String method, String result) { }
        @Override public void riderApproval(String result) { }
        @Override public void contentReview(String result) { }
        @Override public void commentCreate(String result, boolean anonymous) { }
        @Override public void reaction(String kind, String result) { }
        @Override public void reactionDisplayAdjustment(String targetType, String outcome) { }
        @Override public void commentPin(String source, String action, String outcome) { }
        @Override public void refundRequest(String result) { }
        @Override public void notificationSend(String type, String result) { }
        @Override public void followAction(String action, String result) { }
        @Override public void search(String scope) { }
        @Override public void ledgerEntry(String sourceType, String direction) { }
        @Override public void ledgerBalanceNegative(String kind) { }
        @Override public void reconciliationDifference(String kind) { }
        @Override public void idempotentReplay(String scope) { }
        @Override public void quotaExceeded(String kind) { }
        @Override public void durableJobDuration(String jobType, java.time.Duration duration) { }
        @Override public void durableJobRevived(String jobType) { }
        @Override public void outboxAttempt(String queueName, int attempts) { }
        @Override public void accessPolicyCache(String outcome) { }
        @Override public void externalCall(String provider, String outcome, java.time.Duration duration) { }
        @Override public void externalCallCircuitOpen(String provider, boolean open) { }
        @Override public void aiUsageCharged(String outcome) { }
        @Override public void wsDeliveryDropped(String reason) { }
        @Override public void wsRelayCrossInstance(String outcome) { }
        @Override public void mediaMachineReview(String outcome) { }
    }

    /**
     * 只应答 verifySignature 的网关替身：回调承接链路里渠道网关的角色只剩
     * “确认 ChannelCallback 携带的是已验签事实”；create/query/refund 不在本测范围。
     */
    private static final class VerifiedFactGateway implements PaymentGatewayPort {

        private int verifyCalls;
        private String lastSignature;

        @Override
        public boolean supports(PaymentChannel channel) {
            return channel == PaymentChannel.WECHAT;
        }

        @Override
        public boolean verifySignature(ChannelCallback callback) {
            verifyCalls++;
            lastSignature = callback.signature();
            // 已验签的序列号由验签端口钉扎后透传；这里只确认“带序列号 = 入口验签已完成”。
            return PINNED_SERIAL.equals(callback.signature());
        }

        @Override
        public CheckoutTicket createPayment(PaymentOrder order) {
            throw new UnsupportedOperationException("回调链路不触发下单");
        }

        @Override
        public PaymentStatus queryPayment(PaymentOrder order) {
            throw new UnsupportedOperationException("回调链路不触发查询");
        }

        @Override
        public RefundReceipt refund(RefundOrder refund) {
            throw new UnsupportedOperationException("回调链路不触发退款");
        }

        @Override
        public RefundReceipt queryRefund(String outRefundNo) {
            throw new UnsupportedOperationException("回调链路不触发退款查询");
        }

        @Override
        public RefundReceipt refundLatePayment(PaymentOrder order) {
            throw new UnsupportedOperationException("回调链路不触发晚付退款");
        }

        @Override
        public StatementPage fetchStatement(PaymentChannel channel, String merchantId, java.time.LocalDate date,
                                            String cursor) {
            throw new UnsupportedOperationException("回调链路不触发账单拉取");
        }
    }
}
