package com.feige.v2.infrastructure.channel;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.util.Map;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.money.Money;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.PaymentGatewayPort;

/**
 * 天阙 PaaS 支付结果异步通知验签器（paas.tianquetech.com/docs「支付结果异步通知」）。
 *
 * <p>与历史 MD5 协议验签器（{@link TianqueCallbackVerifier}）并列，由部署的
 * {@code feige.v2.payment.tianque.protocol} 决定装配哪一个。协议事实：
 * <ul>
 *   <li>通知是<b>扁平报文</b>（mno/ordNo/uuid/payTime/amt/transactionId/sign…），
 *       验签规则与通用应答一致——去掉 sign、顶层字段 ASCII 升序 {@code k=v&} 拼接后
 *       用<b>天阙平台公钥</b>做 RSA-SHA256 验签（文档明确"一定不要用自己生成的公钥"）；</li>
 *   <li><b>仅交易成功时推送</b>：验签通过即 PAID 事实，没有失败通知可翻译；</li>
 *   <li>应答要求 {@code {"code":"success","msg":"成功"}}，由交付层（PaymentCallbackController）
 *       按协议应答；未正确应答渠道会重试 10 次，幂等由收件箱三元组承担。</li>
 * </ul>
 *
 * <p>网关二次确认核对 {@link TianquePaaSGateway#VERIFIED_MARKER}（PaaS 报文无证书序列号），
 * 与历史渠道同构：确认"事实来自验签入口"，不在 {@link PaymentGatewayPort} 里重验一遍。
 */
public final class TianquePaaSCallbackVerifier implements CallbackSignatureVerifier {

    private final PublicKey platformPublicKey;

    public TianquePaaSCallbackVerifier(String platformPublicKeyPem) {
        this.platformPublicKey = TianquePaaSCodec.parsePublicKey(platformPublicKeyPem);
    }

    @Override
    public Translation verify(RawCallback callback) {
        Objects.requireNonNull(callback, "callback");
        if (callback.channel() != PaymentChannel.TIANQUE) {
            return new Translation(false, null, "非天阙渠道的报文不归本验签器", null, null, null, null, null, null,
                    null);
        }
        String body = callback.body() == null ? "" : callback.body();
        if (body.isBlank()) {
            return rejected("报文为空");
        }
        Map<String, Object> fields;
        try {
            fields = TianquePaaSCodec.parseObject(body);
        } catch (com.feige.v2.kernel.error.V2Exception ex) {
            return rejected("报文 JSON 解析失败: " + ex.getMessage());
        }
        if (!TianquePaaSCodec.verifyNotification(body, platformPublicKey)) {
            return rejected("平台公钥 RSA 验签失败");
        }
        String merchantId = text(fields, "mno");
        String ordNo = text(fields, "ordNo");
        String uuid = text(fields, "uuid");
        String transactionId = text(fields, "transactionId");
        String amt = text(fields, "amt");
        if (merchantId.isBlank() || ordNo.isBlank() || uuid.isBlank() || transactionId.isBlank()
                || amt.isBlank()) {
            return rejected("必备字段缺失（mno/ordNo/uuid/transactionId/amt）");
        }
        long minor;
        try {
            minor = TianquePaaSCodec.minorOf(amt);
        } catch (com.feige.v2.kernel.error.V2Exception ex) {
            return rejected("金额格式非法: " + amt);
        }
        return new Translation(true, TianquePaaSGateway.VERIFIED_MARKER, null, uuid,
                sha256Hex(ordNo + "\n" + body), merchantId, ordNo, transactionId,
                Money.ofMinor(minor, "CNY"), PaymentGatewayPort.ChannelPayOutcome.PAID);
    }

    private static Translation rejected(String reason) {
        return new Translation(false, null, reason, null, null, null, null, null, null, null);
    }

    private static String text(Map<String, Object> fields, String key) {
        Object value = fields.get(key);
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hashed.length * 2);
            for (byte b : hashed) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 缺少 SHA-256", ex);
        }
    }
}
