package com.feige.v2.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import com.feige.v2.money.application.PaymentApplicationService;
import com.feige.v2.money.application.PaymentCallbackApplicationService;
import com.feige.v2.money.domain.payment.PaymentChannel;
import com.feige.v2.money.domain.payment.PaymentState;
import com.feige.v2.money.port.CallbackSignatureVerifier;
import com.feige.v2.kernel.id.PublicId;

/**
 * 天阙回调端口的装配适配（{@link PaymentCallbackConfiguration}）：适配只有一行职责——
 * 原始头 + 原始报文按<b>天阙渠道</b>交给应用服务。钉住两点：渠道标识绝不能错成 WECHAT
 * （错渠道会喂给微信验签器，等于绕过历史协议入口）；报文必须原文透传（签名基于原始字节）。
 */
@DisplayName("PaymentCallbackConfiguration：天阙端口适配")
class PaymentCallbackConfigurationTest {

    @Test
    @DisplayName("适配器把原始头与原文按 TIANQUE 渠道交给应用服务，结果原样返回")
    void adapterDelegatesTianqueChannelWithRawInput() {
        PaymentCallbackApplicationService callbacks = mock(PaymentCallbackApplicationService.class);
        PaymentApplicationService.CallbackResult expected = new PaymentApplicationService.CallbackResult(
                PublicId.random(), PaymentApplicationService.CallbackResult.Status.PAID,
                PaymentState.PAID, PublicId.random(), null);
        when(callbacks.handlePayNotification(any())).thenReturn(expected);

        PaymentCallbackController.TianqueCallbackHandler handler =
                new PaymentCallbackConfiguration().tianqueCallbackHandler(callbacks);
        PaymentApplicationService.CallbackResult result = handler.handleTianquePayNotification(
                Map.of("Content-Type", "application/json"), "{\"notifyId\":\"tq-1\"}");

        assertThat(result).isSameAs(expected);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<CallbackSignatureVerifier.RawCallback> captured =
                ArgumentCaptor.forClass(CallbackSignatureVerifier.RawCallback.class);
        Mockito.verify(callbacks).handlePayNotification(captured.capture());
        CallbackSignatureVerifier.RawCallback raw = captured.getValue();
        assertThat(raw.channel()).isEqualTo(PaymentChannel.TIANQUE);
        assertThat(raw.body()).isEqualTo("{\"notifyId\":\"tq-1\"}");
        assertThat(raw.header("Content-Type")).isEqualTo("application/json");
    }
}
