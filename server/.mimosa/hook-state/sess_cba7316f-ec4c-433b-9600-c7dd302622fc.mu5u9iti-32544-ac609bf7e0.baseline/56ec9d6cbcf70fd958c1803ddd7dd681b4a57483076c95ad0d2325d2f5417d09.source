package com.feige.service.mq;

import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.operation.service.RemindService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.RedisTemplate;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class PaymentCallbackConsumerIdempotencyTest {

    @Mock private PaymentService paymentService;
    @Mock private RemindService remindService;
    @Mock private RedisTemplate<String, Object> redisTemplate;
    @Mock private ScoreRecordService scoreRecordService;
    @Mock private WalletService walletService;
    @Mock private ErrandOrderService errandOrderService;
    @Mock private MqIdempotentService idempotentService;
    @Mock private Channel channel;

    @InjectMocks private PaymentCallbackConsumer paymentCallbackConsumer;

    @BeforeEach
    void setUp() {
        when(idempotentService.checkAndMarkStatus(anyString(), anyBoolean())).thenReturn(MqIdempotentService.CheckResult.FIRST);
    }

    @Test
    @DisplayName("PAY_SUCCESS重复消息只处理一次并ACK")
    void paySuccess_duplicate_skipsAndAcks() throws Exception {
        MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("order-001", "PAY_SUCCESS");
        when(idempotentService.checkAndMarkStatus(anyString(), anyBoolean())).thenReturn(MqIdempotentService.CheckResult.DUPLICATE);

        paymentCallbackConsumer.handlePaymentCallback(msg, channel, 1L);

        verify(channel).basicAck(1L, false);
        verify(paymentService, never()).getOne(any(), anyBoolean());
        verify(remindService, never()).createRemind(any());
        verify(scoreRecordService, never()).addScore(anyString(), anyInt(), anyString(), anyInt());
    }

    @Test
    @DisplayName("REFUND_SUCCESS重复消息只处理一次并ACK")
    void refundSuccess_duplicate_skipsAndAcks() throws Exception {
        MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("order-002", "REFUND_SUCCESS");
        when(idempotentService.checkAndMarkStatus(anyString(), anyBoolean())).thenReturn(MqIdempotentService.CheckResult.DUPLICATE);

        paymentCallbackConsumer.handlePaymentCallback(msg, channel, 2L);

        verify(channel).basicAck(2L, false);
        verify(paymentService, never()).getOne(any(), anyBoolean());
        verify(remindService, never()).createRemind(any());
    }

    @Test
    @DisplayName("TRANSFER_SUCCESS重复消息只处理一次并ACK")
    void transferSuccess_duplicate_skipsAndAcks() throws Exception {
        MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("order-003", "TRANSFER_SUCCESS");
        when(idempotentService.checkAndMarkStatus(anyString(), anyBoolean())).thenReturn(MqIdempotentService.CheckResult.DUPLICATE);

        paymentCallbackConsumer.handlePaymentCallback(msg, channel, 3L);

        verify(channel).basicAck(3L, false);
        verify(paymentService, never()).getOne(any(), anyBoolean());
        verify(remindService, never()).createRemind(any());
    }

    @Test
    @DisplayName("PAY_SUCCESS处理异常时清除幂等标记并NACK")
    void paySuccess_exception_clearsMark_andNacks() throws Exception {
        MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("order-004", "PAY_SUCCESS");
        when(paymentService.getOne(any(), anyBoolean())).thenThrow(new RuntimeException("DB error"));

        assertDoesNotThrow(() -> paymentCallbackConsumer.handlePaymentCallback(msg, channel, 4L));

        verify(idempotentService).clearMark(anyString());
        verify(channel).basicNack(4L, false, false);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
    }

    @Test
    @DisplayName("TRANSFER_SUCCESS正常处理并ACK")
    void transferSuccess_normal_acks() throws Exception {
        MessageProducer.PaymentCallbackMessage msg = new MessageProducer.PaymentCallbackMessage("order-005", "TRANSFER_SUCCESS");
        PayRecord payRecord = new PayRecord();
        payRecord.setUserId("user005");
        payRecord.setOrderNum("order-005");
        payRecord.setAmount(new BigDecimal("30.00"));
        when(paymentService.getOne(any(), anyBoolean())).thenReturn(payRecord);

        paymentCallbackConsumer.handlePaymentCallback(msg, channel, 5L);

        verify(channel).basicAck(5L, false);
        verify(remindService).createRemind(any());
    }
}
