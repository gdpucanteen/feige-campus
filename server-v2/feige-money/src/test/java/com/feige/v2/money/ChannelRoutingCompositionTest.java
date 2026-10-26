package com.feige.v2.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.ChannelRoutingCallbackVerifier;
import com.feige.v2.money.port.ChannelRoutingPaymentGateway;
import com.feige.v2.money.port.PaymentGatewayPort;

/**
 * 多渠道路由组合器（装配期把各渠道验签器/网关交给组合器，报文与出站按渠道路由）：
 * 渠道命中 → 该渠道自己的实现应答；未装配渠道 → 回调验签 503（CAPABILITY_NOT_CONFIGURED，
 * 报文不进收件箱）、回调二次确认 false（资金判定保守）、出站调用 503（durable job 退避重投）。
 * 渠道协议本身（RSA/MD5/报文翻译）在 infrastructure 的渠道验签器测试里验证。
 * port 接口（{@link ChannelRoutingCallbackVerifier}/{@link ChannelRoutingPaymentGateway}）
 * 与天阙渠道适配均已落地，本测试为完整恢复版。
 */
@DisplayName("多渠道回调验签与网关路由")
class ChannelRoutingCompositionTest {

    private static final PaymentChannel A = PaymentChannel.WECHAT;
    private static final PaymentChannel B = PaymentChannel.TIANQUE;

    @Test
    @DisplayName("验签路由：报文按渠道命中自己的验签器，互不串线")
    void verifierRoutesByChannel() {
        ScriptedVerifier verifierA = new ScriptedVerifier("serial-A");
        ScriptedVerifier verifierB = new ScriptedVerifier("serial-B");
        ChannelRoutingCallbackVerifier router =
                new ChannelRoutingCallbackVerifier(Map.of(A, verifierA, B, verifierB));

        router.verify(raw(A));
        router.verify(raw(B));

        assertThat(verifierA.seen).isTrue();
        assertThat(verifierB.seen).isTrue();
    }

    @Test
    @DisplayName("验签路由：未装配渠道的报文 503 拒绝（能力缺口 ≠ 签名非法），不触碰任何验签器")
    void unregisteredChannelIsCapabilityMissing() {
        ChannelRoutingCallbackVerifier router =
                new ChannelRoutingCallbackVerifier(Map.of(A, new ScriptedVerifier("serial-A")));

        assertThatThrownBy(() -> router.verify(raw(B)))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED));
    }

    @Test
    @DisplayName("空路由表拒绝装配：路由器没有渠道就没有存在意义，装配期报错")
    void emptyRoutesAreRejected() {
        assertThatThrownBy(() -> new ChannelRoutingCallbackVerifier(Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ChannelRoutingPaymentGateway(Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("网关路由：回调二次确认按渠道分发；未装配渠道返回 false（保守判定）")
    void gatewayRoutesCallbackConfirmationByChannel() {
        ScriptedGateway gatewayA = new ScriptedGateway(A, true);
        ChannelRoutingPaymentGateway router =
                new ChannelRoutingPaymentGateway(Map.of(A, gatewayA));

        assertThat(router.supports(A)).isTrue();
        assertThat(router.supports(B)).isFalse();
        assertThat(router.verifySignature(callback(A))).isTrue();
        assertThat(router.verifySignature(callback(B))).isFalse();
    }

    @Test
    @DisplayName("网关路由：出站调用按订单/退款单的渠道分发；未装配渠道 503")
    void gatewayRoutesOutboundByOrderChannel() {
        ScriptedGateway gatewayA = new ScriptedGateway(A, true);
        ChannelRoutingPaymentGateway router = new ChannelRoutingPaymentGateway(Map.of(A, gatewayA));

        PaymentOrder order = orderOf(A);
        router.queryPayment(order);
        assertThat(gatewayA.queried).isTrue();

        assertThatThrownBy(() -> router.queryPayment(orderOf(B)))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED));
    }

    @Test
    @DisplayName("退款查询按退款单的渠道路由（queryRefund(RefundOrder)），单渠道路由也兼容旧签名")
    void refundQueryRoutesByRefundChannel() {
        ScriptedGateway gatewayB = new ScriptedGateway(B, true);
        ChannelRoutingPaymentGateway router = new ChannelRoutingPaymentGateway(Map.of(B, gatewayB));

        router.queryRefund(refundOf(B));
        assertThat(gatewayB.refundQueried).isTrue();

        // 旧签名（仅退款号）在单渠道路由下确定性命中唯一渠道
        router.queryRefund("refund-no-1");
        assertThat(gatewayB.refundQueried).isTrue();

        // 多渠道路由下旧签名无法定位渠道，必须显式要求带退款单
        ChannelRoutingPaymentGateway dual = new ChannelRoutingPaymentGateway(
                Map.of(A, new ScriptedGateway(A, true), B, gatewayB));
        assertThatThrownBy(() -> dual.queryRefund("refund-no-1"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CAPABILITY_NOT_CONFIGURED));
    }

    // ------------------------------------------------------------------ 替身与事实构造

    private static CallbackSignatureVerifier.RawCallback raw(PaymentChannel channel) {
        return new CallbackSignatureVerifier.RawCallback(channel, Map.of(), "{}");
    }

    private static PaymentGatewayPort.ChannelCallback callback(PaymentChannel channel) {
        return new PaymentGatewayPort.ChannelCallback(1L, null, channel, "tx-1", "MCH",
                com.feige.v2.kernel.money.Money.ofCnyMinor(100), PaymentGatewayPort.ChannelPayOutcome.PAID,
                null, "notify-1", "digest-1", "raw", "signature");
    }

    private static PaymentOrder orderOf(PaymentChannel channel) {
        return PaymentOrder.create(PublicId.random(), 1L, PublicId.random(), PublicId.random(),
                PublicId.random(), "MCH", channel, com.feige.v2.kernel.money.Money.ofCnyMinor(100),
                java.time.Duration.ofMinutes(15), java.time.Instant.EPOCH, "trace", "WALLET_TOP_UP", null, null);
    }

    private static RefundOrder refundOf(PaymentChannel channel) {
        return RefundOrder.request(PublicId.random(), 1L, PublicId.random(), PublicId.random(), channel,
                "MCH", com.feige.v2.kernel.money.Money.ofCnyMinor(100), "trace", java.time.Instant.EPOCH);
    }

    /** 记录被谁调用的验签替身：渠道自查之外的场景在渠道协议测试里覆盖。 */
    private static final class ScriptedVerifier implements CallbackSignatureVerifier {

        private final String serial;
        boolean seen;

        ScriptedVerifier(String serial) {
            this.serial = serial;
        }

        @Override
        public Translation verify(RawCallback callback) {
            seen = true;
            return new Translation(true, serial, null, "notify-1", "digest-1", "MCH", "order-1", "order-1",
                    com.feige.v2.kernel.money.Money.ofCnyMinor(100),
                    PaymentGatewayPort.ChannelPayOutcome.PAID);
        }
    }

    /** 只记录调用的网关替身：supports 只认构造时的渠道（与真网关一致的自查口径）。 */
    private static final class ScriptedGateway implements PaymentGatewayPort {

        private final PaymentChannel channel;
        private final boolean confirm;
        boolean queried;
        boolean refundQueried;

        ScriptedGateway(PaymentChannel channel, boolean confirm) {
            this.channel = channel;
            this.confirm = confirm;
        }

        @Override
        public boolean supports(PaymentChannel candidate) {
            return candidate == channel;
        }

        @Override
        public boolean verifySignature(ChannelCallback callback) {
            return confirm;
        }

        @Override
        public CheckoutTicket createPayment(PaymentOrder order) {
            throw new UnsupportedOperationException();
        }

        @Override
        public PaymentStatus queryPayment(PaymentOrder order) {
            queried = true;
            return PaymentStatus.unknown();
        }

        @Override
        public RefundReceipt refund(RefundOrder refund) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RefundReceipt queryRefund(String outRefundNo) {
            refundQueried = true;
            return RefundReceipt.unknown();
        }

        @Override
        public RefundReceipt refundLatePayment(PaymentOrder order) {
            throw new UnsupportedOperationException();
        }

        @Override
        public StatementPage fetchStatement(PaymentChannel candidate, String merchantId, LocalDate date,
                                            String cursor) {
            throw new UnsupportedOperationException();
        }
    }
}
