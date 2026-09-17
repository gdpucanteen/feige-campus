package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.WeChatPayConfig;
import com.feige.service.domain.payment.service.impl.PaymentServiceImpl;
import com.feige.service.domain.payment.service.UserWalletService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.user.service.UserService;
import com.feige.service.domain.user.service.VirtualPaymentComplianceService;
import com.feige.service.mq.MessageProducer;
import com.feige.common.event.DomainEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.junit.jupiter.api.extension.ExtendWith;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentCreateValidationCoverageTest {
 @Mock UserService users; @Mock WeChatPayConfig config; @Mock ErrandOrderService errands;
 @Mock SecondhandService secondhand; @Mock WalletService wallet; @Mock UserWalletService userWallet;
 @Mock PaymentCompensationService compensation; @Mock DomainEventPublisher events; @Mock MessageProducer producer;
 @Mock VirtualPaymentComplianceService compliance; @Mock StringRedisTemplate redis;
 private PaymentServiceImpl service;
 @BeforeEach void setUp(){ service=new PaymentServiceImpl(users,config,errands,secondhand,wallet,userWallet,compensation,events,producer,new ObjectMapper(),compliance,redis,mock(com.feige.service.domain.user.service.MinorProtectionService.class)); }
 @Test void secondhandPaymentRejectsMissingOrUnavailableItem(){
  assertThrows(BusinessException.class,()->service.createPayment("app","u","SECONDHAND","",BigDecimal.ONE,"d"));
  when(secondhand.getById("i")).thenReturn(null);
  assertThrows(BusinessException.class,()->service.createPayment("app","u","SECONDHAND","i",BigDecimal.ONE,"d"));
  when(secondhand.getById("i")).thenReturn(new Secondhand().setOrderState(0));
  assertThrows(BusinessException.class,()->service.createPayment("app","u","SECONDHAND","i",BigDecimal.ONE,"d"));
 }
 @Test void rechargeAndDefaultAmountsRejectInvalidValuesBeforeSdk(){
  assertThrows(BusinessException.class,()->service.createPayment("app","u","RECHARGE","b",BigDecimal.ZERO,"d"));
  assertThrows(BusinessException.class,()->service.createPayment("app","u","RECHARGE","b",new BigDecimal("10001"),"d"));
  assertThrows(BusinessException.class,()->service.createPayment("app","u","OTHER","b",null,"d"));
 }
}
