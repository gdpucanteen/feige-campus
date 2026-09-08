package com.feige.service;

import com.feige.common.enums.ErrandOrderState;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.saga.ErrandOrderSaga;
import com.feige.service.saga.SagaOrchestrator;
import com.feige.service.saga.SagaResult;
import com.feige.service.saga.SagaStep;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ErrandOrderSaga: create + payment steps with compensation lambdas, fulfill flow
 */
class ErrandOrderSagaCoverage2Test {

    @Mock private SagaOrchestrator sagaOrchestrator;
    @Mock private ErrandOrderService errandOrderService;
    @Mock private PaymentService paymentService;

    private ErrandOrderSaga saga;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        saga = new ErrandOrderSaga();
        ReflectionTestUtils.setField(saga, "sagaOrchestrator", sagaOrchestrator);
        ReflectionTestUtils.setField(saga, "errandOrderService", errandOrderService);
        ReflectionTestUtils.setField(saga, "paymentService", paymentService);
    }

    private static PaymentService.PaymentResult payResult(String payNumber) {
        return new PaymentService.PaymentResult("n", "s", "t", "st", "p", payNumber);
    }

    private void runActions(List<SagaStep> steps) {
        steps.forEach(s -> s.getAction().run());
    }

    @Test
    void createErrandOrderWithPayment_success() {
        when(sagaOrchestrator.execute(anyString(), anyList())).thenAnswer(inv -> {
            runActions(inv.getArgument(1));
            return SagaResult.success("s1", "ERRAND_ORDER_CREATE");
        });
        ErrandOrder created = new ErrandOrder().setId("o1");
        when(errandOrderService.publishErrand(any(ErrandOrder.class))).thenReturn(created);
        when(paymentService.createPayment(isNull(), eq("u1"), eq("ERRAND"), eq("o1"), any(), anyString()))
                .thenReturn(payResult("pn1"));
        when(errandOrderService.getById("o1")).thenReturn(new ErrandOrder().setId("o1"));

        SagaResult r = saga.createErrandOrderWithPayment("u1", 1, BigDecimal.TEN, "pickup");
        assertTrue(r.isSuccess());
        verify(errandOrderService).updateById(argThat((org.mockito.ArgumentMatcher<ErrandOrder>) o -> "pn1".equals(o.getOrderPayNumber())));
    }

    @Test
    void createErrandOrderWithPayment_longDescription_andCompensation() {
        when(sagaOrchestrator.execute(anyString(), anyList())).thenAnswer(inv -> {
            List<SagaStep> steps = inv.getArgument(1);
            steps.forEach(s -> s.getAction().run());
            steps.forEach(s -> s.getCompensation().run());
            return SagaResult.failed("s1", "ERRAND_ORDER_CREATE", "CREATE_PAYMENT_ORDER", "boom");
        });
        String longDesc = "x".repeat(120);
        when(errandOrderService.publishErrand(any(ErrandOrder.class))).thenReturn(new ErrandOrder().setId("o1"));
        when(paymentService.createPayment(isNull(), anyString(), anyString(), anyString(), any(), anyString()))
                .thenReturn(payResult("pn1"));
        when(errandOrderService.getById("o1")).thenReturn(new ErrandOrder().setId("o1"));
        PayRecord payRecord = new PayRecord().setOrderNum("pn1").setPayState(0);
        when(paymentService.getOne(any(), eq(false))).thenReturn(payRecord);

        SagaResult r = saga.createErrandOrderWithPayment("u1", 1, BigDecimal.TEN, longDesc);
        assertFalse(r.isSuccess());
        verify(errandOrderService).updateErrandStatus("o1", ErrandOrderState.CANCELLED.getCode());
        // BUG-16配套修复: PayState 3=REFUNDING(退款中)并非"已取消"，Saga 补偿不再把待支付订单误写为退款中，
        // 改为仅记录日志等待关单接口兜底 — 断言不再产生任何支付单状态写入
        verify(paymentService, never()).updateById(any(PayRecord.class));

        // compensation skips non-pending record
        when(paymentService.getOne(any(), eq(false))).thenReturn(new PayRecord().setOrderNum("pn1").setPayState(1));
        saga.createErrandOrderWithPayment("u1", 1, BigDecimal.TEN, "desc");
    }

    @Test
    void handlePaymentCompleted_branches() {
        when(sagaOrchestrator.execute(anyString(), anyList())).thenAnswer(inv -> {
            runActions(inv.getArgument(1));
            return SagaResult.success("s2", "PAYMENT_COMPLETED_FULFILL");
        });
        ErrandOrder order = new ErrandOrder().setId("o1");
        when(errandOrderService.getOne(any(), eq(false))).thenReturn(order);
        saga.handlePaymentCompleted("pn1", "u1", "clockin");
        verify(errandOrderService).updateErrandStatus("o1", ErrandOrderState.PAID.getCode());
        saga.handlePaymentCompleted("pn1", "u1", "errand");
        when(errandOrderService.getOne(any(), eq(false))).thenReturn(null);
        saga.handlePaymentCompleted("pn1", "u1", "errand");
    }

    @Test
    void handlePaymentCompleted_compensations() {
        when(sagaOrchestrator.execute(anyString(), anyList())).thenAnswer(inv -> {
            List<SagaStep> steps = inv.getArgument(1);
            steps.forEach(s -> s.getCompensation().run());
            return SagaResult.failed("s2", "PAYMENT_COMPLETED_FULFILL", "FULFILL_ERRAND_ORDER", "boom");
        });
        ErrandOrder order = new ErrandOrder().setId("o1");
        when(errandOrderService.getOne(any(), eq(false))).thenReturn(order);
        saga.handlePaymentCompleted("pn1", "u1", "clockin");
        verify(errandOrderService).updateErrandStatus("o1", ErrandOrderState.EXCEPTION.getCode());
        when(errandOrderService.getOne(any(), eq(false))).thenReturn(null);
        saga.handlePaymentCompleted("pn1", "u1", "errand");
    }
}
