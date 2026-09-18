package com.feige.v2.money.port;

import java.util.Map;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.domain.payment.PaymentChannel;

/**
 * 供应商回调验签端口：输入原始 headers + 原始报文，输出"已验签、已解密、已翻译"的规范化事实。
 *
 * <p>为什么验签在这里而不是在 {@link PaymentGatewayPort#verifySignature}：微信 APIv3 的签名串
 * 是 {@code timestamp\nnonce\nbody\n}，其中 timestamp/nonce 只存在于 HTTP 头部；
 * {@code ChannelCallback} 携带的只有 body 与单一签名字段，无法还原验签输入。
 * 因此密码学验签必须在头部齐全的入口（本端口的实现方，即 infrastructure 的渠道适配器）完成一次；
 * {@code ChannelCallback.signature} 对微信回调携带的是<b>已验签的钉扎证书序列号</b>，
 * 网关端口可用它做二次确认，而不是再做一次 RSA。
 *
 * <p>实现方同时承担报文翻译（解密 resource、解析订单号/金额/状态）：JSON 解析与渠道协议
 * 是适配器细节，feige-money 保持无框架依赖。失败原因（{@code failureReason}）只允许描述
 * 失败类别，不得携带报文片段——响应体会按 400 回给供应商，报文内容只能进受控日志。
 */
public interface CallbackSignatureVerifier {

    /**
     * 验签并翻译。
     *
     * @return {@code verified=false} 时其他字段无意义；{@code verified=true} 时业务字段必须齐备
     */
    Translation verify(RawCallback callback);

    /**
     * 供应商回调原文。
     *
     * @param headers HTTP 头（同名取第一个即可）；签名计算依赖原始字节序，body 一律原文
     * @param body    请求体原文；任何规范化/反序列化后再验签都会失败
     */
    record RawCallback(PaymentChannel channel, Map<String, String> headers, String body) {

        public RawCallback {
            headers = headers == null ? Map.of() : Map.copyOf(headers);
            if (channel == null) {
                throw ErrorCode.VALIDATION_FAILED.of("回调缺少渠道标识");
            }
            if (body == null || body.isBlank()) {
                throw ErrorCode.VALIDATION_FAILED.of("回调缺少原始报文");
            }
        }

        public String header(String name) {
            return headers.get(name);
        }
    }

    /**
     * 验签与翻译结论。
     *
     * @param certificateSerial     验签所用的钉扎平台证书序列号（供应商声称的序列号必须与之一致才放行）
     * @param notificationId        供应商通知唯一 ID（契约 {@code x-idempotency-source: provider-notification}）
     * @param payloadDigest         规范化报文摘要：回调收件箱以 (渠道, 交易号, 摘要) 判重
     * @param merchantId            商户号（解密后明文中的事实，用于归属租户与一致性校验）
     * @param outTradeNo            商户单号；V2 约定它就是本地 {@code paymentOrderId} 的字符串值
     * @param channelTransactionId  渠道交易号锚：微信渠道固定取 out_trade_no（下单与回调两侧一致，
     *                              渠道自建 transaction_id 留在原始报文里供对账，不进状态机）
     * @param paidAmount            渠道申报的实付金额（最小货币单位）；金额一致性由应用服务对照订单判定
     * @param outcome               归一化结论；中间态映射为 PENDING，由后续终态回调或主动查询收敛
     */
    record Translation(boolean verified,
                       String certificateSerial,
                       String failureReason,
                       String notificationId,
                       String payloadDigest,
                       String merchantId,
                       String outTradeNo,
                       String channelTransactionId,
                       Money paidAmount,
                       PaymentGatewayPort.ChannelPayOutcome outcome) {

        public static Translation reject(String reason) {
            return new Translation(false, null, reason, null, null, null, null, null, null, null);
        }
    }
}
