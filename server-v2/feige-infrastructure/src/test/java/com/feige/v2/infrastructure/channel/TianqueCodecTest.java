package com.feige.v2.infrastructure.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

/**
 * 天阙编解码的关键断言：签名算法必须与 V1 生产实现逐字节一致（MD5 大写十六进制、
 * key 字典序、空值不参与），金样向量在 sha 改动时会立刻暴露协议漂移。
 * 响应解析口径：code ∈ {"0","SUCCESS"} 受理；缺 prepayId 视为未受理。
 */
@DisplayName("天阙渠道编解码")
class TianqueCodecTest {

    private static final String MERCHANT_KEY = "tianque-secret";

    @Test
    @DisplayName("签名金样向量：与 V1 generateTianQueSign 逐字节一致")
    void signMatchesV1GoldenVector() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("merchantId", "M1");
        params.put("outTradeNo", "OT20260922001");
        params.put("totalFee", "100");
        params.put("body", "校园订单");
        params.put("openId", "o123");
        params.put("notifyUrl", "https://cb.example/pay");
        params.put("tradeType", "JSAPI");

        // 独立于实现预先算好的 MD5（UTF-8 输入，大写十六进制），算法改动即红。
        assertThat(TianqueCodec.sign(params, MERCHANT_KEY))
                .isEqualTo("0CF0EB51216BE74BA28D4712953BE4A7");
    }

    @Test
    @DisplayName("签名输入按 key 字典序且跳过空值与 sign 自身：换插入顺序、加空值结果不变")
    void signIsOrderIndependentAndSkipsEmptyValues() {
        Map<String, String> one = new LinkedHashMap<>();
        one.put("outTradeNo", "OT-1");
        one.put("merchantId", "M1");
        one.put("body", "");
        one.put("attach", null);
        Map<String, String> two = new LinkedHashMap<>();
        two.put("merchantId", "M1");
        two.put("outTradeNo", "OT-1");

        String first = TianqueCodec.sign(one, MERCHANT_KEY);
        String second = TianqueCodec.sign(two, MERCHANT_KEY);

        assertThat(first).isEqualTo(second).as("排序 + 空值过滤后两条输入的规范串相同");
        // sign 字段自身不得进入签名输入：把已签名请求体原样重算，签名不变。
        Map<String, String> signed = TianqueCodec.refundRequest("M1", "OT-1", 100L, 500L, "OT-1_R1", MERCHANT_KEY);
        assertThat(TianqueCodec.sign(signed, MERCHANT_KEY)).isEqualTo(signed.get("sign"));
    }

    @Test
    @DisplayName("统一下单请求体：金额传分、JSAPI、sign 在请求体内且可复算")
    void unifiedOrderRequestShape() {
        Map<String, String> request = TianqueCodec.unifiedOrderRequest("M1", "OT-2", 4_200L,
                "钱包充值", "o-abc", "https://cb.example/pay", MERCHANT_KEY);

        assertThat(request).containsEntry("tradeType", "JSAPI")
                .containsEntry("totalFee", "4200")
                .containsEntry("outTradeNo", "OT-2")
                .containsKey("sign");
        assertThat(TianqueCodec.sign(request, MERCHANT_KEY)).isEqualTo(request.get("sign"));
        assertThatThrownBy(() -> TianqueCodec.unifiedOrderRequest("M1", "OT-3", 0L,
                "钱包充值", "o-abc", "https://cb.example/pay", MERCHANT_KEY))
                .isInstanceOfSatisfying(V2Exception.class, ex ->
                        assertThat(ex.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    @DisplayName("下单响应解析：code=0 与 SUCCESS 都受理，缺 prepayId 按未受理拒绝")
    void unifiedOrderResponseParsing() {
        TianqueCodec.TianqueUnifiedOrder ok = TianqueCodec.parseUnifiedOrderResponse(
                "{\"code\":\"0\",\"msg\":\"成功\",\"prepayId\":\"prep-1\",\"paySign\":\"sig-1\"}");
        assertThat(ok.prepayId()).isEqualTo("prep-1");
        assertThat(ok.paySign()).isEqualTo("sig-1");

        assertThat(TianqueCodec.parseUnifiedOrderResponse(
                "{\"code\":\"SUCCESS\",\"prepayId\":\"prep-2\",\"paySign\":\"sig-2\"}").prepayId())
                .isEqualTo("prep-2");

        assertThatThrownBy(() -> TianqueCodec.parseUnifiedOrderResponse(
                "{\"code\":\"FAIL\",\"msg\":\"商户号不存在\",\"prepayId\":\"\"}"))
                .isInstanceOfSatisfying(V2Exception.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE);
                    assertThat(ex.retryable()).as("渠道未受理对调用方是可重试的").isTrue();
                });

        assertThatThrownBy(() -> TianqueCodec.parseUnifiedOrderResponse(
                "{\"code\":\"0\",\"msg\":\"成功\"}"))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("退款请求体：refundFee ≤ totalFee，outRefundNo 原样带上")
    void refundRequestShape() {
        Map<String, String> request = TianqueCodec.refundRequest("M1", "OT-4", 300L, 500L, "OT-4_R1", MERCHANT_KEY);
        assertThat(request).containsEntry("refundFee", "300")
                .containsEntry("totalFee", "500")
                .containsEntry("outRefundNo", "OT-4_R1");
        assertThat(TianqueCodec.sign(request, MERCHANT_KEY)).isEqualTo(request.get("sign"));

        assertThatThrownBy(() -> TianqueCodec.refundRequest("M1", "OT-5", 600L, 500L, "OT-5_R1", MERCHANT_KEY))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("受理码判定：null/空串/失败码一律不受理")
    void acceptedResponseJudgement() {
        assertThat(TianqueCodec.isAcceptedResponse("{\"code\":\"0\"}")).isTrue();
        assertThat(TianqueCodec.isAcceptedResponse("{\"code\":\"success\"}")).isTrue();
        assertThat(TianqueCodec.isAcceptedResponse("{\"code\":\"FAIL\"}")).isFalse();
        assertThat(TianqueCodec.isAcceptedResponse("")).isFalse();
        assertThat(TianqueCodec.isAcceptedResponse(null)).isFalse();
    }
}
