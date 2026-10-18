package com.feige.v2.money.application;

import java.util.Map;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.observability.V2Metrics;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.PaymentGatewayPort;

/**
 * 供应商回调入口（契约 {@code POST /api/v2/callbacks/{wechat,tianque}/pay} 的应用层）：
 * 验签 → 商户归属 → 翻译成 {@link PaymentGatewayPort.ChannelCallback} → 复用
 * {@link PaymentApplicationService#handleCallback} 完成收件箱落事实、商户号/金额/订单
 * 一致性校验、状态机迁移、幂等入账与事件发布。
 *
 * <p>三条硬规则：
 * <ol>
 *   <li><b>验签先于一切。</b>渠道验签输入（微信的 timestamp/nonce 头部、天阙的原文报文）只在本层
 *       可得，因此密码学验签在 {@link CallbackSignatureVerifier} 内完成且只做一次；验签失败的报文
 *       连收件箱都不进——收件箱记录要求归属租户，而未验签报文的商户号本身不可信。这与契约描述的
 *       顺序一致（验签 → 一致性校验 → Inbox 落事实）。多渠道时验签器是
 *       {@code ChannelRoutingCallbackVerifier}：按 {@link RawCallback} 的渠道路由到该渠道的验签器，
 *       微信与天阙（MD5 历史协议）绝不互相代验。</li>
 *   <li><b>商户号必须能归属到租户。</b>映射由部署配置注入（{@code merchantTenants}），
 *       未登记的商户号按 {@code PAYMENT_CALLBACK_MERCHANT_MISMATCH} 拒绝，绝不猜测归属。
 *       天阙渠道没有报文内商户号字段，验签器填配置的商户号，同样走这一张登记表。</li>
 *   <li><b>资金事实只在 handleCallback 里发生。</b>本类不做任何金额/状态判定、不发事件、
 *       不写账本——那是 {@code PaymentApplicationService} 已被 CallbackReplayTest 把住的职责，
 *       在这里重复一遍就是第二个真相。</li>
 * </ol>
 *
 * <p>幂等：同一通知重放时（同渠道交易号 + 同报文摘要）收件箱判重生效，第二次调用返回
 * 首次结果（{@code DUPLICATE}），不产生任何新的资金事实或事件。
 */
public class PaymentCallbackApplicationService {

    private final CallbackSignatureVerifier verifier;
    private final PaymentApplicationService payments;
    private final Map<String, Long> merchantTenants;
    private final V2Metrics metrics;

    /**
     * @param merchantTenants 商户号 → 租户 ID 的钉扎映射；key 必须是去空白后的商户号
     */
    public PaymentCallbackApplicationService(CallbackSignatureVerifier verifier,
                                             PaymentApplicationService payments,
                                             Map<String, Long> merchantTenants) {
        this(verifier, payments, merchantTenants, V2Metrics.noop());
    }

    public PaymentCallbackApplicationService(CallbackSignatureVerifier verifier,
                                             PaymentApplicationService payments,
                                             Map<String, Long> merchantTenants,
                                             V2Metrics metrics) {
        this.verifier = Objects.requireNonNull(verifier, "verifier");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.merchantTenants = Map.copyOf(Objects.requireNonNull(merchantTenants, "merchantTenants"));
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    /**
     * 承接一次供应商支付结果通知（渠道由 {@link RawCallback} 携带，验签器按渠道路由）。
     *
     * @throws com.feige.v2.kernel.error.V2Exception 验签失败
     *         ({@code PAYMENT_CALLBACK_SIGNATURE_INVALID})、商户号未登记或与订单不符
     *         ({@code PAYMENT_CALLBACK_MERCHANT_MISMATCH})；金额/订单校验由
     *         {@code handleCallback} 拒绝（{@code PAYMENT_CALLBACK_AMOUNT_MISMATCH} /
     *         {@code PAYMENT_CALLBACK_UNKNOWN_ORDER}）。以上均未产生任何资金事实。
     */
    public PaymentApplicationService.CallbackResult handlePayNotification(
            CallbackSignatureVerifier.RawCallback raw) {
        Objects.requireNonNull(raw, "raw");
        metrics.paymentCallbackReceived(raw.channel().name());
        try {
            CallbackSignatureVerifier.Translation translated = verifier.verify(raw);
            if (!translated.verified()) {
                metrics.paymentCallbackSignatureFailure(raw.channel().name());
                throw ErrorCode.PAYMENT_CALLBACK_SIGNATURE_INVALID.of(translated.failureReason());
            }
            Long tenantId = merchantTenants.get(translated.merchantId());
            if (tenantId == null) {
                metrics.tenantMismatch();
                // 收不到可归属的租户，只能拒收：绝不能按“某个默认租户”入账。
                throw ErrorCode.PAYMENT_CALLBACK_MERCHANT_MISMATCH.of("未登记的商户号，无法归属租户");
            }
            // V2 约定 out_trade_no = 本地支付订单号字符串；非订单号形态的报文留给
            // findByChannelTransaction 兜底，最终由 UNKNOWN_ORDER 明确拒绝。
            PublicId orderId = PublicId.isValid(translated.outTradeNo())
                    ? PublicId.parse(translated.outTradeNo())
                    : null;
            PaymentApplicationService.CallbackResult result = payments.handleCallback(new PaymentGatewayPort.ChannelCallback(
                    tenantId,
                    orderId,
                    raw.channel(),
                    translated.channelTransactionId(),
                    translated.merchantId(),
                    translated.paidAmount(),
                    translated.outcome(),
                    null,
                    translated.notificationId(),
                    translated.payloadDigest(),
                    raw.body(),
                    translated.certificateSerial()));
            metrics.paymentCallbackResult(raw.channel().name(), "success");
            return result;
        } catch (RuntimeException ex) {
            metrics.paymentCallbackResult(raw.channel().name(), "failure");
            throw ex;
        }
    }
}
