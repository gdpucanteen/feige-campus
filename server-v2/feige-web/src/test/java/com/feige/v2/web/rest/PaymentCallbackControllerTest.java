package com.feige.v2.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;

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
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * POST /api/v2/callbacks/wechat/pay（契约 {@code wechatPayCallback}）的交付面行为：
 * 原始报文与验签头必须原样到达应用层；只有受理才回 200 应答体；验签失败 400；
 * 非 POST 与非法媒体类型被拒。无容器：standalone MockMvc + Mockito 替身，
 * 验签与资金语义分别在 infrastructure / money 模块测试里把守。
 */
@DisplayName("POST /api/v2/callbacks/wechat/pay")
class PaymentCallbackControllerTest {

    private static final String BODY = "{\"id\":\"notify-1\",\"event_type\":\"TRANSACTION.SUCCESS\","
            + "\"resource\":{\"ciphertext\":\"kwan-see\",\"nonce\":\"abcdef123456\"}}";

    private PaymentCallbackApplicationService callbacks;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        callbacks = mock(PaymentCallbackApplicationService.class);
        mvc = MockMvcBuilders.standaloneSetup(new PaymentCallbackController(callbacks))
                .setControllerAdvice(new RestErrorHandler())
                .setMessageConverters(new StringHttpMessageConverter(StandardCharsets.UTF_8),
                        new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    @DisplayName("受理成功回 200 SUCCESS 应答体，原始报文与验签头原样到达应用层")
    void acceptedCallbackAnswersProviderAck() throws Exception {
        PaymentApplicationService.CallbackResult paid = new PaymentApplicationService.CallbackResult(
                PublicId.random(), PaymentApplicationService.CallbackResult.Status.PAID,
                com.feige.v2.money.domain.payment.PaymentState.PAID, PublicId.random(), null);
        org.mockito.Mockito.when(callbacks.handleWechatPayNotification(any())).thenReturn(paid);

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
        verify(callbacks).handleWechatPayNotification(captured.capture());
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
        PaymentApplicationService.CallbackResult duplicate = new PaymentApplicationService.CallbackResult(
                PublicId.random(), PaymentApplicationService.CallbackResult.Status.DUPLICATE,
                com.feige.v2.money.domain.payment.PaymentState.PAID, PublicId.random(), null);
        org.mockito.Mockito.when(callbacks.handleWechatPayNotification(any())).thenReturn(duplicate);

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
        org.mockito.Mockito.when(callbacks.handleWechatPayNotification(any()))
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
        org.mockito.Mockito.when(callbacks.handleWechatPayNotification(any()))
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
}
