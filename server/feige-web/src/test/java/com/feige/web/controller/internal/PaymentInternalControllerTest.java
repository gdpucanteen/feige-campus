package com.feige.web.controller.internal;

import com.feige.common.api.dto.PaymentRecordDTO;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Payment内部API控制器测试")
class PaymentInternalControllerTest {

    @InjectMocks
    private PaymentInternalController paymentInternalController;

    @Mock
    private PaymentService paymentService;

    @BeforeEach
    void setUp() {
        // 设置 internalApiToken 字段，使 validateInternalToken 校验通过
        org.springframework.test.util.ReflectionTestUtils.setField(
                paymentInternalController, "internalApiToken", "test-token");
    }

    @Test
    @DisplayName("正常场景 - 创建支付记录")
    void testCreatePayment_success() {
        when(paymentService.save(any(PayRecord.class))).thenReturn(true);

        PaymentRecordDTO dto = paymentInternalController.createPayment(
                "user001", new BigDecimal("9.90"), "ADMIRE", "打赏");

        assertNotNull(dto);
        assertEquals("user001", dto.getUserId());
        assertEquals(new BigDecimal("9.90"), dto.getAmount());
        assertEquals("ADMIRE", dto.getOrderType());
        assertEquals("INTERNAL", dto.getPayMethod());
        assertEquals(0, dto.getStatus());
        verify(paymentService).save(any(PayRecord.class));
    }

    @Test
    @DisplayName("正常场景 - 创建大额支付记录")
    void testCreatePayment_largeAmount() {
        when(paymentService.save(any(PayRecord.class))).thenReturn(true);

        PaymentRecordDTO dto = paymentInternalController.createPayment(
                "user002", new BigDecimal("9999.99"), "ERRAND", "跑腿大单");

        assertNotNull(dto);
        assertEquals("user002", dto.getUserId());
        assertEquals(new BigDecimal("9999.99"), dto.getAmount());
        assertEquals("ERRAND", dto.getOrderType());
    }

    @Test
    @DisplayName("正常场景 - 根据订单号获取支付记录")
    void testGetPaymentByOrderNum_success() {
        PayRecord record = new PayRecord();
        record.setId(1L);
        record.setOrderNum("order001");
        record.setUserId("user001");
        record.setAmount(new BigDecimal("10.00"));
        record.setPayState(1);
        record.setOrderType("ERRAND");
        record.setPayType("WECHAT");
        record.setTransactionId("tx001");
        when(paymentService.paySearchStatus("order001")).thenReturn(record);

        PaymentRecordDTO dto = paymentInternalController.getPaymentByOrderNum("order001");

        assertNotNull(dto);
        assertEquals("order001", dto.getOrderNum());
        assertEquals("user001", dto.getUserId());
        assertEquals(new BigDecimal("10.00"), dto.getAmount());
        assertEquals(1, dto.getStatus());
        assertEquals("WECHAT", dto.getPayMethod());
    }

    @Test
    @DisplayName("边界条件 - 订单号不存在返回null")
    void testGetPaymentByOrderNum_notFound_returnsNull() {
        when(paymentService.paySearchStatus("order999")).thenReturn(null);

        PaymentRecordDTO dto = paymentInternalController.getPaymentByOrderNum("order999");

        assertNull(dto);
    }

    @Test
    @DisplayName("正常场景 - 退款成功")
    void testRefund_success() {
        PayRecord record = new PayRecord();
        record.setAmount(new BigDecimal("10.00"));
        record.setOrderNum("order001");
        when(paymentService.paySearchStatus("order001")).thenReturn(record);
        when(paymentService.refundWithOrderNum(new BigDecimal("10.00"), "order001")).thenReturn(1);

        Boolean result = paymentInternalController.refund("order001", "用户退款");

        assertTrue(result);
    }

    @Test
    @DisplayName("边界条件 - 退款失败(订单不存在)")
    void testRefund_orderNotFound_returnsFalse() {
        when(paymentService.paySearchStatus("order999")).thenReturn(null);

        Boolean result = paymentInternalController.refund("order999", "用户退款");

        assertFalse(result);
    }

    @Test
    @DisplayName("边界条件 - 退款失败(退款服务返回0)")
    void testRefund_refundFailed_returnsFalse() {
        PayRecord record = new PayRecord();
        record.setAmount(new BigDecimal("10.00"));
        when(paymentService.paySearchStatus("order001")).thenReturn(record);
        when(paymentService.refundWithOrderNum(new BigDecimal("10.00"), "order001")).thenReturn(0);

        Boolean result = paymentInternalController.refund("order001", "退款失败");

        assertFalse(result);
    }

    @Test
    @DisplayName("边界条件 - 退款成功验证refundWithOrderNum调用参数")
    void testRefund_verifyRefundCall() {
        PayRecord record = new PayRecord();
        record.setAmount(new BigDecimal("50.00"));
        record.setOrderNum("order005");
        when(paymentService.paySearchStatus("order005")).thenReturn(record);
        when(paymentService.refundWithOrderNum(new BigDecimal("50.00"), "order005")).thenReturn(1);

        Boolean result = paymentInternalController.refund("order005", "商品退款");

        assertTrue(result);
        verify(paymentService).refundWithOrderNum(new BigDecimal("50.00"), "order005");
    }
}
