package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.service.impl.PaymentServiceImpl;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.mq.MessageProducer;
import com.feige.common.event.DomainEventPublisher;
import com.wechat.pay.java.core.RSAAutoCertificateConfig;
import com.wechat.pay.java.core.http.DefaultHttpClientBuilder;
import com.wechat.pay.java.core.http.HttpClient;
import com.wechat.pay.java.core.http.AbstractHttpClient;
import com.wechat.pay.java.core.http.HttpResponse;
import com.wechat.pay.java.core.http.JsonResponseBody;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.MockedConstruction;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentVirtualHttpCoverageTest extends MybatisPlusTestBase {
    @Test
    void virtualPaymentBuildsSignedOrderAndPersistsRecord() {
        PayRecordMapper mapper = mock(PayRecordMapper.class);
        VirtualPaymentComplianceService compliance = mock(VirtualPaymentComplianceService.class);
        UserService users = mock(UserService.class);
        WeChatPayConfig config = mock(WeChatPayConfig.class);
        PaymentServiceImpl service = service(mapper, users, config, compliance);
        when(compliance.isVirtual("vip")).thenReturn(true);
        when(users.getPublicUserInfo("u1")).thenReturn(new User().setOpenId("openid-1"));
        RSAAutoCertificateConfig sdkConfig = mock(RSAAutoCertificateConfig.class);
        when(config.getSdkConfig()).thenReturn(sdkConfig);
        when(config.getMerchantId()).thenReturn("merchant-1");
        when(config.getApiV3Key()).thenReturn("api-key-1");
        when(mapper.insert(any(com.feige.service.domain.payment.entity.PayRecord.class))).thenReturn(1);
        JsonResponseBody body = mock(JsonResponseBody.class);
        when(body.getBody()).thenReturn("{\"prepay_id\":\"prepay-1\"}");
        HttpResponse<JsonResponseBody> response = mock(HttpResponse.class);
        when(response.getServiceResponse()).thenReturn(body);
        AbstractHttpClient httpClient = mock(AbstractHttpClient.class);
        doReturn(response).when(httpClient).execute(any(), eq(JsonResponseBody.class));

        try (MockedConstruction<DefaultHttpClientBuilder> ignored = mockConstruction(DefaultHttpClientBuilder.class,
                (builder, context) -> {
                    when(builder.config(any())).thenReturn(builder);
                    when(builder.build()).thenReturn(httpClient);
                })) {
            var result = service.createVirtualPayment("app-1", "u1", "VIP", "biz-1", new BigDecimal("1.25"), null);
            assertEquals("prepay_id=prepay-1", result.pkg());
            assertEquals(13, result.virtualAmount());
            assertEquals("VIP", result.bizType());
            verify(mapper).insert(argThat((com.feige.service.domain.payment.entity.PayRecord record) -> "VIRTUAL".equals(record.getPayType())
                    && record.getAmount().compareTo(new BigDecimal("1.25")) == 0));
        }
    }

    @Test
    void virtualPaymentRejectsProviderResponseWithoutPrepayIdAndNetworkFailure() {
        PayRecordMapper mapper = mock(PayRecordMapper.class);
        VirtualPaymentComplianceService compliance = mock(VirtualPaymentComplianceService.class);
        UserService users = mock(UserService.class);
        WeChatPayConfig config = mock(WeChatPayConfig.class);
        PaymentServiceImpl service = service(mapper, users, config, compliance);
        when(compliance.isVirtual("vip")).thenReturn(true);
        when(users.getPublicUserInfo("u1")).thenReturn(new User().setOpenId("openid-1"));
        RSAAutoCertificateConfig sdkConfig = mock(RSAAutoCertificateConfig.class);
        when(config.getSdkConfig()).thenReturn(sdkConfig);
        when(config.getMerchantId()).thenReturn("merchant-1");
        when(config.getApiV3Key()).thenReturn("api-key-1");
        AbstractHttpClient httpClient = mock(AbstractHttpClient.class);
        JsonResponseBody body = mock(JsonResponseBody.class);
        when(body.getBody()).thenReturn("{\"message\":\"declined\"}");
        HttpResponse<JsonResponseBody> response = mock(HttpResponse.class);
        when(response.getServiceResponse()).thenReturn(body);
        doReturn(response).when(httpClient).execute(any(), eq(JsonResponseBody.class));
        try (MockedConstruction<DefaultHttpClientBuilder> ignored = mockConstruction(DefaultHttpClientBuilder.class,
                (builder, context) -> {
                    when(builder.config(any())).thenReturn(builder);
                    when(builder.build()).thenReturn(httpClient);
                })) {
            assertThrows(BusinessException.class,
                    () -> service.createVirtualPayment("app-1", "u1", "VIP", "biz-1", BigDecimal.ONE, "desc"));
        }

        reset(httpClient);
        doThrow(new IllegalStateException("network down")).when(httpClient).execute(any(), eq(JsonResponseBody.class));
        try (MockedConstruction<DefaultHttpClientBuilder> ignored = mockConstruction(DefaultHttpClientBuilder.class,
                (builder, context) -> {
                    when(builder.config(any())).thenReturn(builder);
                    when(builder.build()).thenReturn(httpClient);
                })) {
            assertThrows(BusinessException.class,
                    () -> service.createVirtualPayment("app-1", "u1", "VIP", "biz-1", BigDecimal.ONE, "desc"));
        }
    }

    private PaymentServiceImpl service(PayRecordMapper mapper, UserService users, WeChatPayConfig config,
                                       VirtualPaymentComplianceService compliance) {
        PaymentServiceImpl service = new PaymentServiceImpl(users, config, mock(ErrandOrderService.class),
                mock(SecondhandService.class), mock(WalletService.class), mock(UserWalletService.class),
                mock(PaymentCompensationService.class), mock(DomainEventPublisher.class), mock(MessageProducer.class),
                new ObjectMapper(), compliance, mock(StringRedisTemplate.class),
                mock(com.feige.service.domain.user.service.MinorProtectionService.class));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        return service;
    }
}
