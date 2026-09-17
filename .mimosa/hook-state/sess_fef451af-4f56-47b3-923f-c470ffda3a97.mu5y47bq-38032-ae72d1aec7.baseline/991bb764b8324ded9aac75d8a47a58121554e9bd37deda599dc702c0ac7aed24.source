package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.impl.PaymentServiceImpl;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.mq.MessageProducer;
import com.feige.common.event.DomainEventPublisher;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;
import org.springframework.data.redis.core.ValueOperations;
import java.math.BigDecimal;

class PaymentVirtualValidationTest {
    @Test
    void virtualPaymentValidatesBusinessTypeAndAmountBeforeExternalCalls() {
        VirtualPaymentComplianceService compliance = mock(VirtualPaymentComplianceService.class);
        PaymentServiceImpl service = new PaymentServiceImpl(mock(UserService.class), mock(WeChatPayConfig.class),
                mock(ErrandOrderService.class), mock(SecondhandService.class), mock(WalletService.class),
                mock(UserWalletService.class), mock(PaymentCompensationService.class), mock(DomainEventPublisher.class),
                mock(MessageProducer.class), new ObjectMapper(), compliance, mock(StringRedisTemplate.class),
                mock(com.feige.service.domain.user.service.MinorProtectionService.class));
        assertThrows(BusinessException.class, () -> service.createVirtualPayment("app", "u", "", "b", BigDecimal.ONE, "d"));
        when(compliance.isVirtual("normal")).thenReturn(false);
        assertThrows(BusinessException.class, () -> service.createVirtualPayment("app", "u", "normal", "b", BigDecimal.ONE, "d"));
        when(compliance.isVirtual("coin")).thenReturn(true);
        assertThrows(BusinessException.class, () -> service.createVirtualPayment("app", "u", "coin", "b", BigDecimal.ZERO, "d"));
        assertThrows(BusinessException.class, () -> service.createVirtualPayment("app", "u", "coin", "b", new BigDecimal("10001"), "d"));
    }

    @Test
    void virtualPaymentRejectsWhenSdkIsUnavailableAfterUserValidation() {
        VirtualPaymentComplianceService compliance = mock(VirtualPaymentComplianceService.class);
        UserService users = mock(UserService.class);
        WeChatPayConfig config = mock(WeChatPayConfig.class);
        PaymentServiceImpl service = new PaymentServiceImpl(users, config,
                mock(ErrandOrderService.class), mock(SecondhandService.class), mock(WalletService.class),
                mock(UserWalletService.class), mock(PaymentCompensationService.class), mock(DomainEventPublisher.class),
                mock(MessageProducer.class), new ObjectMapper(), compliance, mock(StringRedisTemplate.class),
                mock(com.feige.service.domain.user.service.MinorProtectionService.class));
        when(compliance.isVirtual("coin")).thenReturn(true);
        when(users.getPublicUserInfo("u")).thenReturn(new User().setOpenId("openid"));
        when(config.getSdkConfig()).thenReturn(null);

        assertThrows(BusinessException.class,
                () -> service.createVirtualPayment("app", "u", "coin", "biz", BigDecimal.ONE, "desc"));
        verify(config).getSdkConfig();
    }

    @Test
    void tianqueFallbackRejectsDuplicateReservation() {
        WeChatPayConfig config = mock(WeChatPayConfig.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked") ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.setIfAbsent(anyString(), anyString(), any())).thenReturn(false);
        PaymentServiceImpl service = new PaymentServiceImpl(mock(UserService.class), config,
                mock(ErrandOrderService.class), mock(SecondhandService.class), mock(WalletService.class),
                mock(UserWalletService.class), mock(PaymentCompensationService.class), mock(DomainEventPublisher.class),
                mock(MessageProducer.class), new ObjectMapper(), mock(VirtualPaymentComplianceService.class), redis,
                mock(com.feige.service.domain.user.service.MinorProtectionService.class));
        assertThrows(BusinessException.class,
                () -> service.createPaymentByTianQue("app", "u", "RECHARGE", "b", BigDecimal.ONE, "d"));
        verify(ops).setIfAbsent(anyString(), eq("1"), any());
    }
}
