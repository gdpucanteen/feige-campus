package com.feige.web.controller.internal;

import com.feige.common.api.dto.PaymentRecordDTO;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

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

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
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

    @Test
    @DisplayName("内部支付接口在未配置令牌时拒绝创建记录")
    void testCreatePayment_missingToken_rejected() {
        org.springframework.test.util.ReflectionTestUtils.setField(
                paymentInternalController, "internalApiToken", "");

        var ex = assertThrows(com.feige.common.exception.BusinessException.class,
                () -> paymentInternalController.createPayment(
                        "user001", new BigDecimal("10.00"), "ERRAND", "internal order"));

        assertEquals(com.feige.common.result.ErrorCode.UNAUTHORIZED.getCode(), ex.getCode());
        verifyNoInteractions(paymentService);
    }

    @Test
    @DisplayName("内部支付接口在HTTP请求令牌错误时拒绝查询")
    void testGetPayment_wrongRequestToken_rejected() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Internal-Token", "wrong-token");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        var ex = assertThrows(com.feige.common.exception.BusinessException.class,
                () -> paymentInternalController.getPaymentByOrderNum("order001"));

        assertEquals(com.feige.common.result.ErrorCode.UNAUTHORIZED.getCode(), ex.getCode());
        verifyNoInteractions(paymentService);
    }

    @Test
    @DisplayName("内部支付接口在HTTP请求令牌正确时查询并映射支付记录")
    void testGetPayment_matchingRequestToken_succeeds() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Internal-Token", "test-token");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        PayRecord record = new PayRecord()
                .setId(5L)
                .setOrderNum("order005")
                .setUserId("user005")
                .setAmount(new BigDecimal("3.50"))
                .setPayState(0)
                .setPayType("INTERNAL")
                .setOrderType("SCORE");
        when(paymentService.paySearchStatus("order005")).thenReturn(record);

        PaymentRecordDTO dto = paymentInternalController.getPaymentByOrderNum("order005");

        assertEquals("5", dto.getId());
        assertEquals("user005", dto.getUserId());
        assertEquals(new BigDecimal("3.50"), dto.getAmount());
        assertEquals("INTERNAL", dto.getPayMethod());
        verify(paymentService).paySearchStatus("order005");
    }
}
