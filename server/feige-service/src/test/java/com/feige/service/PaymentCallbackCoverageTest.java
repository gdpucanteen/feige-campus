package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.enums.PayState;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.mapper.PayRecordMapper;
import com.feige.service.domain.payment.service.impl.PaymentServiceImpl;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.mq.MessageProducer;
import com.feige.common.event.DomainEventPublisher;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentCallbackCoverageTest extends MybatisPlusTestBase {
    @Mock PayRecordMapper mapper; @Mock UserService users; @Mock WeChatPayConfig config;
    private PaymentServiceImpl service;
    @BeforeEach void setUp() {
        service = spy(new PaymentServiceImpl(users, config, mock(ErrandOrderService.class), mock(SecondhandService.class),
                mock(WalletService.class), mock(UserWalletService.class), mock(PaymentCompensationService.class),
                mock(DomainEventPublisher.class), mock(MessageProducer.class), new ObjectMapper(),
                mock(VirtualPaymentComplianceService.class), mock(StringRedisTemplate.class),
                mock(com.feige.service.domain.user.service.MinorProtectionService.class)));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
    }
    @Test void paySearchStatusMissingOrderThrows() {
        doReturn(null).when(service).getOne(any(), eq(false));
        assertThrows(BusinessException.class, () -> service.paySearchStatus("missing"));
    }
    @Test void paySearchStatusReturnsLocalWhenSdkUnavailable() {
        PayRecord record = new PayRecord().setOrderNum("o1").setPayState(0);
        doReturn(record).when(service).getOne(any(), eq(false));
        when(config.getJsapiService()).thenReturn(null);
        assertSame(record, service.paySearchStatus("o1"));
    }
    @Test void callbackIgnoresMissingAndIdempotentRecordsAndRejectsAmountMismatch() {
        doReturn(null).when(service).getOne(any(), eq(false));
        assertDoesNotThrow(() -> service.handlePaySuccess("missing", "tx"));
        PayRecord paid = new PayRecord().setOrderNum("paid").setPayState(PayState.PAID.getCode()).setAmount(new BigDecimal("1"));
        doReturn(paid).when(service).getOne(any(), eq(false));
        assertDoesNotThrow(() -> service.handlePaySuccess("paid", "tx", null, new BigDecimal("1")));
        assertThrows(BusinessException.class, () -> service.handlePaySuccess("paid", "tx", null, new BigDecimal("2")));
    }
}
