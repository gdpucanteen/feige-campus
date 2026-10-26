package com.feige.v2.infrastructure.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.money.port.PaymentGatewayPort;

/**
 * 天阙 PaaS 协议（编解码 / 回调验签）的协议事实测试。
 *
 * <p>RSA 测试密钥复用 {@link WechatPayGatewayTest#generateKeys()} 在进程内生成的那两对
 * （商户私钥加签 + 平台公钥验签，双钥分离与生产同构），本类不引入第二套密钥生成路径；
 * 密钥是进程内随机材料，不是可用凭据。网关出站的传输层测试在 {@link TianquePaaSGatewayTest}。
 */
class TianquePaaSProtocolTest {

    private static final String ORG = "60471956";
    private static final String MCH = "399200623916234";

    private static PrivateKey merchantPrivate;
    private static PublicKey merchantPublic;
    private static PrivateKey platformPrivate;
    private static PublicKey platformPublic;

    @BeforeAll
    static void keys() throws Exception {
        WechatPayGatewayTest.generateKeys();
        merchantPrivate = WechatPayGatewayTest.merchantKey.getPrivate();
        merchantPublic = WechatPayGatewayTest.merchantKey.getPublic();
        platformPrivate = WechatPayGatewayTest.platformKey.getPrivate();
        platformPublic = WechatPayGatewayTest.platformKey.getPublic();
    }

    // ------------------------------------------------------------------ 编解码

    @Test
    @DisplayName("canonical：顶层字段 ASCII 排序、复合值取紧凑 JSON、空值与 sign 不参与")
    void canonicalSortsAndSkipsEmptyAndSign() {
        // reqData 用显式有序构造（Map.of 键序不稳定）：复合值的 JSON 串保留构造序参与签名。
        Map<String, Object> reqData = new LinkedHashMap<>();
        reqData.put("ordNo", "A1");
        reqData.put("mno", MCH);
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("version", "1.0");
        fields.put("reqData", reqData);
        fields.put("sign", "should-not-participate");
        fields.put("reqId", "id-1");
        fields.put("empty", "");
        assertThat(TianquePaaSCodec.canonicalOf(fields))
                .isEqualTo("reqData={\"ordNo\":\"A1\",\"mno\":\"" + MCH + "\"}&reqId=id-1&version=1.0");
    }

    @Test
    @DisplayName("金额边界换算：分↔元（两位小数），非法元字符串拒绝")
    void moneyConversion() {
        assertThat(TianquePaaSCodec.yuanOf(2500L)).isEqualTo("25.00");
        assertThat(TianquePaaSCodec.yuanOf(1L)).isEqualTo("0.01");
        assertThat(TianquePaaSCodec.minorOf("0.01")).isEqualTo(1L);
        assertThat(TianquePaaSCodec.minorOf("25")).isEqualTo(2500L);
        assertThatThrownBy(() -> TianquePaaSCodec.minorOf("25.005"))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> TianquePaaSCodec.minorOf("abc"))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("请求封包的 canonical 与重解析一致，签名可被配对公钥验回（roundtrip）")
    void signedRequestRoundtrip() {
        Map<String, Object> reqData = new LinkedHashMap<>();
        reqData.put("mno", MCH);
        reqData.put("ordNo", "0195f6d2-9c7a-7cc0-8f4a-3d1e2b4c5d6f");
        reqData.put("amt", "25.00");
        String request = TianquePaaSCodec.signedRequest(ORG, "req-1", reqData, "20261024120000",
                merchantPrivate);
        Map<String, Object> parsed = TianquePaaSCodec.parseObject(request);
        String canonical = TianquePaaSCodec.canonicalOf(parsed);
        // canonical 以 orgId 开头、reqData 以紧凑 JSON 参与、sign 不在场（Map.of 键序不稳定，
        // reqData 内部顺序断言改为字段级而非整串比对）。
        assertThat(canonical).startsWith("orgId=" + ORG + "&reqData={")
                .contains("\"ordNo\":\"0195f6d2-9c7a-7cc0-8f4a-3d1e2b4c5d6f\"")
                .contains("\"amt\":\"25.00\"")
                .doesNotContain("sign=")
                .endsWith("&reqId=req-1&signType=RSA&timestamp=20261024120000&version=1.0");
        // 商户私钥的签名用其配对公钥验回（生产中验签方为天阙平台公钥）
        assertThat(TianquePaaSCodec.verifyNotification(request, merchantPublic)).isTrue();
    }

    @Test
    @DisplayName("verifyResponse：code!=0000 按渠道拒绝；错钥验签按协议漂移拒绝")
    void verifyResponseRejects() {
        String rejected = "{\"code\":\"9999\",\"msg\":\"参数错误\"}";
        assertThatThrownBy(() -> TianquePaaSCodec.verifyResponse(rejected, platformPublic))
                .isInstanceOf(V2Exception.class);
        // 商户私钥签的应答拿平台公钥验：必须失败（不能"解析不了就当通过"）
        Map<String, Object> body = new TreeMap<>();
        body.put("code", "0000");
        body.put("msg", "操作成功");
        body.put("orgId", ORG);
        body.put("reqId", "req-1");
        body.put("respData", Map.of("bizCode", "0000"));
        body.put("signType", "RSA");
        body.put("sign", TianquePaaSCodec.sign(TianquePaaSCodec.canonicalOf(body), merchantPrivate));
        assertThatThrownBy(() -> TianquePaaSCodec.verifyResponse(
                TianquePaaSCodec.toJson(body), platformPublic))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("验签失败");
    }

    // ------------------------------------------------------------------ 回调验签

    @Test
    @DisplayName("支付通知：平台私钥签名通过并翻译 PAID 事实；篡改/缺字段拒绝")
    void callbackVerifierTranslatesAndRejects() {
        TianquePaaSCallbackVerifier verifier = new TianquePaaSCallbackVerifier(pemOf(platformPublic));

        CallbackSignatureVerifier.Translation translated = verifier.verify(
                new CallbackSignatureVerifier.RawCallback(PaymentChannel.TIANQUE, Map.of(),
                        signedNotification(Map.of(
                                "mno", MCH,
                                "ordNo", "0195f6d2-9c7a-7cc0-8f4a-3d1e2b4c5d6f",
                                "uuid", "tq-uuid-1",
                                "transactionId", "4200001234567890",
                                "payTime", "20261024121122",
                                "amt", "25.00",
                                "payType", "WECHAT"))));
        assertThat(translated.verified()).isTrue();
        assertThat(translated.merchantId()).isEqualTo(MCH);
        assertThat(translated.outTradeNo()).isEqualTo("0195f6d2-9c7a-7cc0-8f4a-3d1e2b4c5d6f");
        assertThat(translated.channelTransactionId()).isEqualTo("4200001234567890");
        assertThat(translated.paidAmount().minor()).isEqualTo(2500L);
        assertThat(translated.outcome()).isEqualTo(PaymentGatewayPort.ChannelPayOutcome.PAID);
        assertThat(translated.certificateSerial()).isEqualTo(TianquePaaSGateway.VERIFIED_MARKER);

        // 金额被篡改：合法签名的报文被改金额后验签必失败（模拟中间人篡改，不是重新签名）
        String tampered = signedNotification(Map.of(
                "mno", MCH,
                "ordNo", "0195f6d2-9c7a-7cc0-8f4a-3d1e2b4c5d6f",
                "uuid", "tq-uuid-1",
                "transactionId", "4200001234567890",
                "payTime", "20261024121122",
                "amt", "25.00",
                "payType", "WECHAT")).replace("25.00", "0.01");
        assertThat(verifier.verify(new CallbackSignatureVerifier.RawCallback(
                PaymentChannel.TIANQUE, Map.of(), tampered)).verified()).isFalse();

        // 缺 transactionId：即使验签通过也按必备字段缺失拒绝
        assertThat(verifier.verify(new CallbackSignatureVerifier.RawCallback(PaymentChannel.TIANQUE,
                Map.of(), signedNotification(Map.of(
                        "mno", MCH,
                        "ordNo", "0195f6d2-9c7a-7cc0-8f4a-3d1e2b4c5d6f",
                        "uuid", "tq-uuid-1",
                        "payTime", "20261024121122",
                        "amt", "25.00")))).verified()).isFalse();
    }

    /** 组装扁平通知并用平台私钥加签（生产中签名来自天阙平台）。 */
    private static String signedNotification(Map<String, String> fields) {
        Map<String, Object> body = new TreeMap<>(fields);
        body.put("timeStamp", "1789000000");
        body.put("sign", TianquePaaSCodec.sign(TianquePaaSCodec.canonicalOf(body), platformPrivate));
        return TianquePaaSCodec.toJson(body);
    }

    private static String pemOf(PublicKey key) {
        StringBuilder pem = new StringBuilder("-----BEGIN PUBLIC KEY-----\n");
        String base64 = Base64.getEncoder().encodeToString(key.getEncoded());
        for (int i = 0; i < base64.length(); i += 64) {
            pem.append(base64, i, Math.min(base64.length(), i + 64)).append('\n');
        }
        return pem.append("-----END PUBLIC KEY-----").toString();
    }
}
