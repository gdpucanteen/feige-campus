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
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.mq.MessageProducer;
import com.feige.common.event.DomainEventPublisher;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;
import java.math.BigDecimal;

class PaymentVirtualValidationTest {
    @Test
    void virtualPaymentValidatesBusinessTypeAndAmountBeforeExternalCalls() {
        VirtualPaymentComplianceService compliance = mock(VirtualPaymentComplianceService.class);
        PaymentServiceImpl service = new PaymentServiceImpl(mock(UserService.class), mock(WeChatPayConfig.class),
                mock(ErrandOrderService.class), mock(SecondhandService.class), mock(WalletService.class),
                mock(UserWalletService.class), mock(PaymentCompensationService.class), mock(DomainEventPublisher.class),
                mock(MessageProducer.class), new ObjectMapper(), compliance, mock(StringRedisTemplate.class));
        assertThrows(BusinessException.class, () -> service.createVirtualPayment("app", "u", "", "b", BigDecimal.ONE, "d"));
        when(compliance.isVirtual("normal")).thenReturn(false);
        assertThrows(BusinessException.class, () -> service.createVirtualPayment("app", "u", "normal", "b", BigDecimal.ONE, "d"));
        when(compliance.isVirtual("coin")).thenReturn(true);
        assertThrows(BusinessException.class, () -> service.createVirtualPayment("app", "u", "coin", "b", BigDecimal.ZERO, "d"));
        assertThrows(BusinessException.class, () -> service.createVirtualPayment("app", "u", "coin", "b", new BigDecimal("10001"), "d"));
    }
}
