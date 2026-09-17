package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.common.enums.ErrandOrderState;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.operation.entity.Remind;
import com.feige.service.domain.operation.service.RemindService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.mq.MessageProducer.PaymentCallbackMessage;
import com.feige.service.mq.MqIdempotentService;
import com.feige.service.mq.PaymentCallbackConsumer;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.RedisTemplate;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * PaymentCallbackConsumer 剩余缺口覆盖
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PaymentCallbackConsumerCoverage2Test extends MybatisPlusTestBase {
    @Mock private PaymentService paymentService;
    @Mock private RemindService remindService;
    @Mock private RedisTemplate<String, Object> redisTemplate;
    @Mock private ScoreRecordService scoreRecordService;
    @Mock private WalletService walletService;
    @Mock private ErrandOrderService errandOrderService;
    @Mock private MqIdempotentService idempotentService;
    @Mock private Channel channel;

    private PaymentCallbackConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new PaymentCallbackConsumer();
        org.springframework.test.util.ReflectionTestUtils.setField(consumer, "paymentService", paymentService);
        org.springframework.test.util.ReflectionTestUtils.setField(consumer, "remindService", remindService);
        org.springframework.test.util.ReflectionTestUtils.setField(consumer, "redisTemplate", redisTemplate);
        org.springframework.test.util.ReflectionTestUtils.setField(consumer, "scoreRecordService", scoreRecordService);
        org.springframework.test.util.ReflectionTestUtils.setField(consumer, "walletService", walletService);
        org.springframework.test.util.ReflectionTestUtils.setField(consumer, "errandOrderService", errandOrderService);
        org.springframework.test.util.ReflectionTestUtils.setField(consumer, "idempotentService", idempotentService);
    }

    private void invoke(PaymentCallbackMessage msg) throws Exception {
        consumer.handlePaymentCallback(msg, channel, 1L);
    }

    @Test
    void handlePaymentCallback_idempotentSkipAndAck() throws Exception {
        when(idempotentService.checkAndMarkStatus(anyString(), eq(true))).thenReturn(MqIdempotentService.CheckResult.DUPLICATE);
        invoke(new PaymentCallbackMessage("o1", "PAY_SUCCESS"));
        verify(channel).basicAck(1L, false);
        verify(paymentService, never()).getOne(any(), anyBoolean());
    }

    @Test
    void handlePaymentCallback_unknownEventAndAllHandlers() throws Exception {
        when(idempotentService.checkAndMarkStatus(anyString(), eq(true))).thenReturn(MqIdempotentService.CheckResult.FIRST);
        when(paymentService.getOne(any(LambdaQueryWrapper.class), eq(false))).thenReturn(null);
        invoke(new PaymentCallbackMessage("o1", "UNKNOWN_EVENT"));
        invoke(new PaymentCallbackMessage("o1", "PAY_SUCCESS"));
        invoke(new PaymentCallbackMessage("o1", "REFUND_SUCCESS"));
        invoke(new PaymentCallbackMessage("o1", "TRANSFER_SUCCESS"));
        invoke(new PaymentCallbackMessage("o1", "FULFILL_RETRY"));
        invoke(new PaymentCallbackMessage("o1", "RIDER_INCOME_COMPENSATE"));
        verify(channel, times(6)).basicAck(1L, false);
    }

    @Test
    void handlePaymentCallback_exceptionNacksAndClearsMark() throws Exception {
        when(idempotentService.checkAndMarkStatus(anyString(), eq(true))).thenReturn(MqIdempotentService.CheckResult.FIRST);
        when(paymentService.getOne(any(), anyBoolean())).thenThrow(new IllegalStateException("db down"));
        invoke(new PaymentCallbackMessage("o1", "PAY_SUCCESS"));
        verify(idempotentService).clearMark("payment-callback-o1-PAY_SUCCESS");
        verify(channel).basicNack(1L, false, false);
        doThrow(new IllegalStateException("ack down")).when(channel).basicNack(anyLong(), anyBoolean(), anyBoolean());
        invoke(new PaymentCallbackMessage("o1", "PAY_SUCCESS"));
    }

    @Test
    void handlePaySuccess_pointsForRechargeAndVip() {
        PayRecord recharge = new PayRecord().setOrderNum("o1").setUserId("u1").setOrderType("RECHARGE")
                .setAmount(new BigDecimal("10.5"));
        when(paymentService.getOne(any(LambdaQueryWrapper.class), eq(false))).thenReturn(recharge);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handlePaySuccess", "o1");
        verify(scoreRecordService).addScore(eq("u1"), eq(8), eq("o1"), eq(105));

        PayRecord vip = new PayRecord().setOrderNum("o2").setUserId("u2").setOrderType("VIP")
                .setAmount(new BigDecimal("5"));
        when(paymentService.getOne(any(LambdaQueryWrapper.class), eq(false))).thenReturn(vip);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handlePaySuccess", "o2");

        PayRecord other = new PayRecord().setOrderNum("o3").setUserId("u3").setOrderType("SECONDHAND")
                .setAmount(new BigDecimal("1"));
        when(paymentService.getOne(any(LambdaQueryWrapper.class), eq(false))).thenReturn(other);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handlePaySuccess", "o3");
        verify(scoreRecordService, times(2)).addScore(anyString(), anyInt(), anyString(), anyInt());

        doThrow(new IllegalStateException("score down")).when(scoreRecordService).addScore(anyString(), anyInt(), anyString(), anyInt());
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handlePaySuccess", "o1");
    }

    @Test
    void handlePaySuccess_recordMissing() {
        when(paymentService.getOne(any(LambdaQueryWrapper.class), eq(false))).thenReturn(null);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handlePaySuccess", "o1");
        verify(remindService, never()).createRemind(any());
    }

    @Test
    void refundAndTransferHandlers() {
        PayRecord refund = new PayRecord().setOrderNum("o1").setUserId("u1").setAmount(new BigDecimal("10"))
                .setRefundAmount(new BigDecimal("8"));
        when(paymentService.getOne(any(LambdaQueryWrapper.class), eq(false))).thenReturn(refund);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handleRefundSuccess", "o1");
        verify(remindService).createRemind(any(Remind.class));

        PayRecord refundNoAmount = new PayRecord().setOrderNum("o2").setUserId("u2").setAmount(new BigDecimal("10"));
        when(paymentService.getOne(any(LambdaQueryWrapper.class), eq(false))).thenReturn(refundNoAmount);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handleRefundSuccess", "o2");

        when(paymentService.getOne(any(LambdaQueryWrapper.class), eq(false))).thenReturn(null);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handleRefundSuccess", "o3");

        PayRecord transfer = new PayRecord().setOrderNum("t1").setUserId("u1").setAmount(new BigDecimal("20"));
        when(paymentService.getOne(any(LambdaQueryWrapper.class), eq(false))).thenReturn(transfer);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handleTransferSuccess", "t1");
        when(paymentService.getOne(any(LambdaQueryWrapper.class), eq(false))).thenReturn(null);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handleTransferSuccess", "t2");
    }

    @Test
    void sendNotification_swallowsRemindAndWsErrors() throws Exception {
        doThrow(new IllegalStateException("remind down")).when(remindService).createRemind(any(Remind.class));
        when(redisTemplate.convertAndSend(anyString(), any())).thenThrow(new IllegalStateException("redis down"));
        PayRecord r = new PayRecord().setOrderNum("o1").setUserId("u1").setOrderType("X").setAmount(BigDecimal.ONE);
        when(paymentService.getOne(any(LambdaQueryWrapper.class), eq(false))).thenReturn(r);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handlePaySuccess", "o1");
        doNothing().when(remindService).createRemind(any(Remind.class));
        doReturn(null).when(redisTemplate).convertAndSend(anyString(), any());
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handlePaySuccess", "o1");
        verify(redisTemplate, times(2)).convertAndSend(startsWith("feige:ws:push:"), any());
    }

    @Test
    void handleFulfillRetry_successAndRethrow() throws Exception {
        doNothing().when(paymentService).retryFulfillOrder("o1");
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handleFulfillRetry", "o1");
        doThrow(new IllegalStateException("retry down")).when(paymentService).retryFulfillOrder("o2");
        assertThrows(IllegalStateException.class,
                () -> org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handleFulfillRetry", "o2"));
    }

    private ErrandOrder finishedOrder() {
        return new ErrandOrder().setId("e1").setOrderState(ErrandOrderState.FINISHED.getCode())
                .setApplicantId("rider1").setOrderCost(new BigDecimal("30")).setOrderTitle("t");
    }

    @Test
    void handleRiderIncomeCompensate_branches() {
        when(idempotentService.checkAndMark("rider_income_compensate:e1")).thenReturn(false);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handleRiderIncomeCompensate", "e1");
        verify(errandOrderService, never()).getById(anyString());

        when(idempotentService.checkAndMark(anyString())).thenReturn(true);
        when(errandOrderService.getById("e1")).thenReturn(null);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handleRiderIncomeCompensate", "e1");

        when(errandOrderService.getById("e1")).thenReturn(new ErrandOrder().setId("e1").setOrderState(0));
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handleRiderIncomeCompensate", "e1");

        when(errandOrderService.getById("e1")).thenReturn(
                new ErrandOrder().setId("e1").setOrderState(ErrandOrderState.FINISHED.getCode()));
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handleRiderIncomeCompensate", "e1");

        when(errandOrderService.getById("e1")).thenReturn(finishedOrder().setOrderCost(new BigDecimal("-1")));
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handleRiderIncomeCompensate", "e1");

        when(errandOrderService.getById("e1")).thenReturn(finishedOrder().setOrderCost(new BigDecimal("99999")));
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handleRiderIncomeCompensate", "e1");

        when(errandOrderService.getById("e1")).thenReturn(finishedOrder());
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handleRiderIncomeCompensate", "e1");
        verify(walletService).addIncome(eq("rider1"), eq("e1"), eq(new BigDecimal("30")), anyString());
    }

    @Test
    void handleRiderIncomeCompensate_clearsMarkOnFailure() {
        when(idempotentService.checkAndMark(anyString())).thenReturn(true);
        when(errandOrderService.getById("e1")).thenThrow(new IllegalStateException("db down"));
        assertThrows(IllegalStateException.class,
                () -> org.springframework.test.util.ReflectionTestUtils.invokeMethod(consumer, "handleRiderIncomeCompensate", "e1"));
        verify(idempotentService).clearMark("rider_income_compensate:e1");
    }
}
