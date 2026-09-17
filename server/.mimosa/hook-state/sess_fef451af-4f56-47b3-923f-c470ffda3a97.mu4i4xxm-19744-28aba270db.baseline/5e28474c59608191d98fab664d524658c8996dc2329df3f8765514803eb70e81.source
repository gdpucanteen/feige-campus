package com.feige.service;

import com.feige.service.domain.operation.service.RemindService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.mq.MessageProducer.PaymentCallbackMessage;
import com.feige.service.mq.MqIdempotentService;
import com.feige.service.mq.PaymentCallbackConsumer;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

@ExtendWith(MockitoExtension.class)
class PaymentCallbackConsumerCoverageTest {

    @Mock private PaymentService paymentService;
    @Mock private RemindService remindService;
    @Mock private RedisTemplate<String, Object> redisTemplate;
    @Mock private MqIdempotentService idempotentService;
    @Mock private ErrandOrderService errandOrderService;
    @Mock private com.feige.service.domain.payment.service.WalletService walletService;
    @Mock private Channel channel;

    private PaymentCallbackConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new PaymentCallbackConsumer();
        ReflectionTestUtils.setField(consumer, "paymentService", paymentService);
        ReflectionTestUtils.setField(consumer, "remindService", remindService);
        ReflectionTestUtils.setField(consumer, "redisTemplate", redisTemplate);
        ReflectionTestUtils.setField(consumer, "idempotentService", idempotentService);
        ReflectionTestUtils.setField(consumer, "errandOrderService", errandOrderService);
        ReflectionTestUtils.setField(consumer, "walletService", walletService);
        when(idempotentService.checkAndMarkStatus(anyString(), anyBoolean())).thenReturn(MqIdempotentService.CheckResult.FIRST);
    }

    @Test
    void refundNotificationStillPushesAndAcknowledgesWhenPersistenceFails() throws Exception {
        PayRecord record = new PayRecord().setUserId("u1").setOrderNum("refund-1")
                .setAmount(new BigDecimal("20.00")).setRefundAmount(new BigDecimal("7.50"));
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(record);
        doThrow(new IllegalStateException("remind database unavailable")).when(remindService).createRemind(any());

        consumer.handlePaymentCallback(new PaymentCallbackMessage("refund-1", "REFUND_SUCCESS"), channel, 9L);

        verify(remindService).createRemind(any());
        verify(redisTemplate).convertAndSend(anyString(), any());
        verify(channel).basicAck(9L, false);
    }

    @Test
    void refundNotificationStillAcknowledgesWhenWebsocketPushFails() throws Exception {
        PayRecord record = new PayRecord().setUserId("u2").setOrderNum("refund-2")
                .setAmount(new BigDecimal("3.00"));
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(record);
        doThrow(new IllegalStateException("redis unavailable"))
                .when(redisTemplate).convertAndSend(anyString(), any());

        consumer.handlePaymentCallback(new PaymentCallbackMessage("refund-2", "REFUND_SUCCESS"), channel, 10L);

        verify(remindService).createRemind(any());
        verify(redisTemplate).convertAndSend(anyString(), any());
        verify(channel).basicAck(10L, false);
    }

    @Test
    void callbackHandlesMissingRecordsAndDuplicateMessagesWithoutSideEffects() throws Exception {
        when(idempotentService.checkAndMarkStatus(anyString(), anyBoolean())).thenReturn(MqIdempotentService.CheckResult.DUPLICATE);
        consumer.handlePaymentCallback(new PaymentCallbackMessage("duplicate", "PAY_SUCCESS"), channel, 11L);
        verify(channel).basicAck(11L, false);
        verifyNoInteractions(paymentService, remindService, redisTemplate);

        when(idempotentService.checkAndMarkStatus(anyString(), anyBoolean())).thenReturn(MqIdempotentService.CheckResult.FIRST);
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(null);
        consumer.handlePaymentCallback(new PaymentCallbackMessage("missing", "TRANSFER_SUCCESS"), channel, 12L);
        consumer.handlePaymentCallback(new PaymentCallbackMessage("missing", "REFUND_SUCCESS"), channel, 13L);
        verify(channel).basicAck(12L, false);
        verify(channel).basicAck(13L, false);
        verifyNoInteractions(remindService, redisTemplate);
    }

    @Test
    void riderCompensationRejectsInvalidStateAmountsAndClearsMarkOnFailure() throws Exception {
        when(idempotentService.checkAndMarkStatus(anyString(), anyBoolean())).thenReturn(MqIdempotentService.CheckResult.FIRST);
        when(idempotentService.checkAndMark(startsWith("rider_income_compensate:"))).thenReturn(true);

        when(errandOrderService.getById("not-finished")).thenReturn(
                new com.feige.service.domain.errand.entity.ErrandOrder().setOrderState(1));
        consumer.handlePaymentCallback(new PaymentCallbackMessage("not-finished", "RIDER_INCOME_COMPENSATE"), channel, 14L);
        verify(channel).basicAck(14L, false);
        verify(walletService, never()).addIncome(anyString(), anyString(), any(), anyString());

        when(errandOrderService.getById("zero")).thenReturn(
                new com.feige.service.domain.errand.entity.ErrandOrder().setOrderState(com.feige.common.enums.ErrandOrderState.FINISHED.getCode())
                        .setApplicantId("rider").setOrderCost(BigDecimal.ZERO));
        consumer.handlePaymentCallback(new PaymentCallbackMessage("zero", "RIDER_INCOME_COMPENSATE"), channel, 15L);
        verify(channel).basicAck(15L, false);

        when(errandOrderService.getById("too-large")).thenReturn(
                new com.feige.service.domain.errand.entity.ErrandOrder().setId("too-large")
                        .setOrderState(com.feige.common.enums.ErrandOrderState.FINISHED.getCode())
                        .setApplicantId("rider").setOrderCost(new BigDecimal("10000.01")));
        consumer.handlePaymentCallback(new PaymentCallbackMessage("too-large", "RIDER_INCOME_COMPENSATE"), channel, 16L);
        verify(channel).basicAck(16L, false);

        when(errandOrderService.getById("wallet-failure")).thenReturn(
                new com.feige.service.domain.errand.entity.ErrandOrder().setId("wallet-failure")
                        .setOrderState(com.feige.common.enums.ErrandOrderState.FINISHED.getCode())
                        .setApplicantId("rider").setOrderCost(BigDecimal.TEN));
        doThrow(new IllegalStateException("wallet down")).when(walletService)
                .addIncome(eq("rider"), eq("wallet-failure"), eq(BigDecimal.TEN), anyString());
        consumer.handlePaymentCallback(new PaymentCallbackMessage("wallet-failure", "RIDER_INCOME_COMPENSATE"), channel, 17L);
        verify(idempotentService, times(2)).clearMark(contains("wallet-failure"));
        verify(channel).basicNack(17L, false, false);
    }
}
