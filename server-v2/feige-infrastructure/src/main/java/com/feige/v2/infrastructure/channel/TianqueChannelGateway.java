package com.feige.v2.infrastructure.channel;

import java.time.LocalDate;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentOrder;
import com.feige.v2.money.domain.payment.RefundOrder;
import com.feige.v2.money.port.PaymentGatewayPort;

/**
 * 天阙渠道网关：目前<b>只有回调半区</b>。回调资金事实的网关二次确认
 * （{@code PaymentApplicationService#handleCallback} 的 {@code verifySignature}）核对
 * {@link TianqueCallbackVerifier#VERIFIED_MARKER}——验签入口用 MD5 钉过的事实才放行；
 * MD5 历史协议没有第二份可确认的材料（无证书序列号），这一步确认的是
 * "事实来自验签入口"而不是再做一次验签。
 *
 * <p>出站半区（统一下单/退款/查询/账单）显式拒绝而不是假装支持：{@code TianqueCodec}
 * 已把协议报文备好（见其统一下单/退款两段），但渠道密钥装配、HTTP 传输与 durable job
 * 的出站接入是独立交付面——在它落地之前，任何 TIANQUE 渠道订单的出站动作都按
 * {@code CAPABILITY_NOT_CONFIGURED}（503）退避重投，绝不悄悄走微信网关。
 */
public final class TianqueChannelGateway implements PaymentGatewayPort {

    private static final String WHY = "天阙渠道出站能力未接入（统一下单/退款/查询/账单待渠道网关交付面），"
            + "历史协议回调通道仅受理通知";

    @Override
    public boolean supports(PaymentChannel channel) {
        return channel == PaymentChannel.TIANQUE;
    }

    @Override
    public boolean verifySignature(ChannelCallback callback) {
        Objects.requireNonNull(callback, "callback");
        if (!supports(callback.channel())) {
            return false;
        }
        return TianqueCallbackVerifier.VERIFIED_MARKER.equals(callback.signature());
    }

    @Override
    public CheckoutTicket createPayment(PaymentOrder order) {
        throw refuse();
    }

    @Override
    public PaymentStatus queryPayment(PaymentOrder order) {
        throw refuse();
    }

    @Override
    public RefundReceipt refund(RefundOrder refund) {
        throw refuse();
    }

    @Override
    public RefundReceipt queryRefund(String outRefundNo) {
        throw refuse();
    }

    @Override
    public RefundReceipt refundLatePayment(PaymentOrder order) {
        throw refuse();
    }

    @Override
    public StatementPage fetchStatement(PaymentChannel channel, String merchantId, LocalDate statementDate,
                                        String cursor) {
        throw refuse();
    }

    @Override
    public boolean canImportStatements() {
        return false;
    }

    private static com.feige.v2.kernel.error.V2Exception refuse() {
        return ErrorCode.CAPABILITY_NOT_CONFIGURED.of(WHY);
    }
}
