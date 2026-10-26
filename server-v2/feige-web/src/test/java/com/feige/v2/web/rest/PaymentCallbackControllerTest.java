package com.feige.v2.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.PaymentCallbackApplicationService;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.web.error.RestErrorHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * POST /api/v2/callbacks/wechat/pay 与 /api/v2/callbacks/tianque/pay 的交付面行为：
 * 原始报文与验签头必须原样到达应用层；只有受理才回 200 应答体；验签失败 400；
 * 非 POST 与非法媒体类型被拒。无容器：standalone MockMvc + Mockito 替身，
 * 验签与资金语义分别在 infrastructure / money 模块测试里把守。
 *
 * <p>天阙路由（契约 {@code tianquePayCallback}）是<b>独立的历史协议入口</b>：交付层只做
 * 路由与供应商应答协议，验签/翻译/Inbox 全部在 {@link PaymentCallbackController.TianqueCallbackHandler}
 * 端口实现（PaymentCallbackConfiguration 适配 → 应用服务按渠道路由 → infrastructure 的
 * {@code TianqueCallbackVerifier}）内完成；端口未装配时 fail-closed 503，
 * 绝不把天阙报文喂给微信验签器。
 */
@DisplayName("POST /api/v2/callbacks/{wechat,tianque}/pay")
class PaymentCallbackControllerTest {

    private static final String BODY = "{\"id\":\"notify-1\",\"event_type\":\"TRANSACTION.SUCCESS\","
            + "\"resource\":{\"ciphertext\":\"kwan-see\",\"nonce\":\"abcdef123456\"}}";
    private static final String TIANQUE_BODY = "{\"notifyId\":\"tq-20260301-0001\",\"out_trade_no\":\""
            + "0195f6d2-9c7a-7cc0-8f4a-3d1e2b4c5d6f\",\"totalFeeMinor\":1200,\"currency\":\"CNY\","
            + "\"trade_status\":\"TRADE_SUCCESS\",\"sign\":\"md5-sign-here\"}";

    private PaymentCallbackApplicationService callbacks;
    @SuppressWarnings("unchecked")
    private final ObjectProvider<PaymentCallbackController.TianqueCallbackHandler> tianque =
            mock(ObjectProvider.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        callbacks = mock(PaymentCallbackApplicationService.class);
        mvc = MockMvcBuilders.standaloneSetup(new PaymentCallbackController(callbacks, tianque))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new StringHttpMessageConverter(StandardCharsets.UTF_8),
                        new JacksonJsonHttpMessageConverter())
                .build();
    }

    private static PaymentApplicationService.CallbackResult result(
            PaymentApplicationService.CallbackResult.Status status) {
        return new PaymentApplicationService.CallbackResult(PublicId.random(), status,
                com.feige.v2.money.domain.payment.PaymentState.PAID, PublicId.random(), null);
    }

    @Test
    @DisplayName("受理成功回 200 SUCCESS 应答体，原始报文与验签头原样到达应用层")
    void acceptedCallbackAnswersProviderAck() throws Exception {
        when(callbacks.handlePayNotification(any())).thenReturn(result(
                PaymentApplicationService.CallbackResult.Status.PAID));

        mvc.perform(post("/api/v2/callbacks/wechat/pay")
                        .contentType("application/json")
                        .characterEncoding(StandardCharsets.UTF_8)
                        .content(BODY)
                        .header("Wechatpay-Timestamp", "1789000000")
                        .header("Wechatpay-Nonce", "abcdef123456")
                        .header("Wechatpay-Signature", "sig-b64")
                        .header("Wechatpay-Serial", "SERIAL-WECHAT-1")
                        .header("X-Feige-Trace-Id", "4bf92f3577b34da6a3ce929d0e0e4736"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.message").value("PAID"));

        ArgumentCaptor<CallbackSignatureVerifier.RawCallback> captured =
                ArgumentCaptor.forClass(CallbackSignatureVerifier.RawCallback.class);
        verify(callbacks).handlePayNotification(captured.capture());
        CallbackSignatureVerifier.RawCallback raw = captured.getValue();
        assertThat(raw.channel()).isEqualTo(PaymentChannel.WECHAT);
        assertThat(raw.body()).isEqualTo(BODY);
        assertThat(raw.header("Wechatpay-Timestamp")).isEqualTo("1789000000");
        assertThat(raw.header("Wechatpay-Signature")).isEqualTo("sig-b64");
        assertThat(raw.header("Wechatpay-Serial")).isEqualTo("SERIAL-WECHAT-1");
    }

    @Test
    @DisplayName("重复通知同样 200：由应用层收件箱判重，走 DUPLICATE 语义")
    void duplicateCallbackStillAnswersSuccess() throws Exception {
        when(callbacks.handlePayNotification(any())).thenReturn(result(
                PaymentApplicationService.CallbackResult.Status.DUPLICATE));

        mvc.perform(post("/api/v2/callbacks/wechat/pay")
                        .contentType("application/json")
                        .content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.message").value("DUPLICATE"));
    }

    @Test
    @DisplayName("验签失败 400 + PAYMENT_CALLBACK_SIGNATURE_INVALID 错误信封")
    void forgedCallbackAnswers400() throws Exception {
        when(callbacks.handlePayNotification(any()))
                .thenThrow(ErrorCode.PAYMENT_CALLBACK_SIGNATURE_INVALID.of("签名与报文不一致"));

        mvc.perform(post("/api/v2/callbacks/wechat/pay")
                        .contentType("application/json")
                        .content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PAYMENT_CALLBACK_SIGNATURE_INVALID"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("应用层未预期的失败按 500 透出，让供应商重试")
    void unexpectedFailureAnswers500() throws Exception {
        when(callbacks.handlePayNotification(any()))
                .thenThrow(new IllegalStateException("boom"));

        mvc.perform(post("/api/v2/callbacks/wechat/pay")
                        .contentType("application/json")
                        .content(BODY))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
    }

    @Test
    @DisplayName("非 POST 拒绝：GET 回 405，不触发应用层")
    void nonPostIsRejected() throws Exception {
        mvc.perform(get("/api/v2/callbacks/wechat/pay"))
                .andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(callbacks);
    }

    @Test
    @DisplayName("非 JSON 媒体类型 415：回调只承认供应商声明的报文格式")
    void wrongContentTypeIsRejected() throws Exception {
        mvc.perform(post("/api/v2/callbacks/wechat/pay")
                        .contentType("text/plain")
                        .content(BODY))
                .andExpect(status().isUnsupportedMediaType());
        verifyNoInteractions(callbacks);
    }

    @Test
    @DisplayName("空报文 400：验签输入不完整，连应用层都不进")
    void emptyBodyIsRejected() throws Exception {
        mvc.perform(post("/api/v2/callbacks/wechat/pay")
                        .contentType("application/json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verifyNoInteractions(callbacks);
    }

    // ------------------------------------------------------------------ 天阙历史协议入口

    @Test
    @DisplayName("天阙受理成功回协议应答 {code:success,msg:成功}；原始报文与头原样到端口，且绝不进微信应用服务")
    void tianqueCallbackRoutesToDedicatedPort() throws Exception {
        PaymentCallbackController.TianqueCallbackHandler handler =
                mock(PaymentCallbackController.TianqueCallbackHandler.class);
        when(tianque.getIfAvailable()).thenReturn(handler);
        when(handler.handleTianquePayNotification(any(), any())).thenReturn(result(
                PaymentApplicationService.CallbackResult.Status.PAID));

        mvc.perform(post("/api/v2/callbacks/tianque/pay")
                        .contentType("application/json")
                        .characterEncoding(StandardCharsets.UTF_8)
                        .content(TIANQUE_BODY)
                        .header("Tq-Sign", "md5-sign-here")
                        .header("Tq-Notify-Id", "tq-20260301-0001")
                        .header("X-Feige-Trace-Id", "4bf92f3577b34da6a3ce929d0e0e4736"))
                .andExpect(status().isOk())
                // 天阙协议钉死小写 success + 字段名 msg（PaaS 文档；旧 SUCCESS/message 是微信侧形状）
                .andExpect(jsonPath("$.code").value("success"))
                .andExpect(jsonPath("$.msg").value("成功"));

        ArgumentCaptor<Map<String, String>> headers = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<String> raw = ArgumentCaptor.forClass(String.class);
        verify(handler).handleTianquePayNotification(headers.capture(), raw.capture());
        assertThat(raw.getValue()).isEqualTo(TIANQUE_BODY);
        assertThat(headers.getValue().get("Tq-Sign")).isEqualTo("md5-sign-here");
        assertThat(headers.getValue().get("Tq-Notify-Id")).isEqualTo("tq-20260301-0001");
        // 天阙报文绝不许喂给微信验签器（"不得强行解析成微信 DTO"的交付层守卫）
        verifyNoInteractions(callbacks);
    }

    @Test
    @DisplayName("天阙重复通知同样 200 协议应答（业务结论对渠道无差别）：判重由复用的 Inbox 完成")
    void tianqueDuplicateStillAnswersSuccess() throws Exception {
        PaymentCallbackController.TianqueCallbackHandler handler =
                mock(PaymentCallbackController.TianqueCallbackHandler.class);
        when(tianque.getIfAvailable()).thenReturn(handler);
        when(handler.handleTianquePayNotification(any(), any())).thenReturn(result(
                PaymentApplicationService.CallbackResult.Status.DUPLICATE));

        mvc.perform(post("/api/v2/callbacks/tianque/pay")
                        .contentType("application/json")
                        .content(TIANQUE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("success"))
                .andExpect(jsonPath("$.msg").value("成功"));
    }

    @Test
    @DisplayName("天阙验签失败 400 错误信封：供应商按非 2xx 自动重试")
    void tianqueSignatureFailureIs400() throws Exception {
        PaymentCallbackController.TianqueCallbackHandler handler =
                mock(PaymentCallbackController.TianqueCallbackHandler.class);
        when(tianque.getIfAvailable()).thenReturn(handler);
        when(handler.handleTianquePayNotification(any(), any()))
                .thenThrow(ErrorCode.PAYMENT_CALLBACK_SIGNATURE_INVALID.of("MD5 签名不匹配"));

        mvc.perform(post("/api/v2/callbacks/tianque/pay")
                        .contentType("application/json")
                        .content(TIANQUE_BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PAYMENT_CALLBACK_SIGNATURE_INVALID"));
    }

    @Test
    @DisplayName("端口未装配 fail-closed 503：不假装受理，让供应商按非 2xx 重试")
    void tianquePortUnwiredIsFailClosed() throws Exception {
        when(tianque.getIfAvailable()).thenReturn(null);

        mvc.perform(post("/api/v2/callbacks/tianque/pay")
                        .contentType("application/json")
                        .content(TIANQUE_BODY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CAPABILITY_NOT_CONFIGURED"));
        verifyNoInteractions(callbacks);
    }

    @Test
    @DisplayName("天阙路由非 POST 同样 405；非 JSON 415")
    void tianqueRouteMethodAndMediaTypeGuards() throws Exception {
        mvc.perform(get("/api/v2/callbacks/tianque/pay"))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(post("/api/v2/callbacks/tianque/pay")
                        .contentType("text/plain")
                        .content(TIANQUE_BODY))
                .andExpect(status().isUnsupportedMediaType());
        verifyNoInteractions(callbacks);
    }
}
