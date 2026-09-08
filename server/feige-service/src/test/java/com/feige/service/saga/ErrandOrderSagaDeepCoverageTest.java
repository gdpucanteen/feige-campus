package com.feige.service.saga;

import com.feige.common.enums.ErrandOrderState;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ErrandOrderSagaDeepCoverageTest {
    @Mock SagaOrchestrator orchestrator;
    @Mock ErrandOrderService errandService;
    @Mock PaymentService paymentService;

    @Test
    void createSagaExecutesBothActionsAndLinksPaymentNumber() {
        ErrandOrderSaga saga = newSaga();
        ErrandOrder created = new ErrandOrder().setId("errand-1");
        when(errandService.publishErrand(any())).thenReturn(created);
        when(errandService.getById("errand-1")).thenReturn(created);
        when(paymentService.createPayment(isNull(), eq("user-1"), eq("ERRAND"), eq("errand-1"),
                eq(new BigDecimal("12.50")), eq("description")))
                .thenReturn(new PaymentService.PaymentResult("nonce", "sig", "time", "RSA", "pkg", "pay-1"));
        when(orchestrator.execute(eq("ERRAND_ORDER_CREATE"), anyList())).thenAnswer(invocation -> {
            List<SagaStep> steps = invocation.getArgument(1);
            steps.get(0).getAction().run();
            steps.get(1).getAction().run();
            assertEquals("pay-1", created.getOrderPayNumber());
            return SagaResult.success("saga-1", "ERRAND_ORDER_CREATE");
        });

        SagaResult result = saga.createErrandOrderWithPayment("user-1", 3, new BigDecimal("12.50"), "description");

        assertTrue(result.isSuccess());
        ArgumentCaptor<ErrandOrder> orderCaptor = ArgumentCaptor.forClass(ErrandOrder.class);
        verify(errandService).publishErrand(orderCaptor.capture());
        assertEquals("user-1", orderCaptor.getValue().getPublisherId());
        assertEquals(3, orderCaptor.getValue().getSchoolId());
        verify(errandService).updateById(created);
    }

    @Test
    void createSagaCompensationsCancelOrderAndPendingPayment() {
        ErrandOrderSaga saga = newSaga();
        ErrandOrder created = new ErrandOrder().setId("errand-2");
        when(errandService.publishErrand(any())).thenReturn(created);
        when(errandService.getById("errand-2")).thenReturn(created);
        when(paymentService.createPayment(any(), any(), any(), any(), any(), any()))
                .thenReturn(new PaymentService.PaymentResult("n", "s", "t", "RSA", "p", "pay-2"));
        PayRecord pending = new PayRecord().setOrderNum("pay-2").setPayState(0);
        when(paymentService.getOne(any(), eq(false))).thenReturn(pending);
        final SagaStep[] captured = new SagaStep[2];
        when(orchestrator.execute(anyString(), anyList())).thenAnswer(invocation -> {
            List<SagaStep> steps = invocation.getArgument(1);
            captured[0] = steps.get(0);
            captured[1] = steps.get(1);
            steps.get(0).getAction().run();
            steps.get(1).getAction().run();
            steps.get(1).getCompensation().run();
            steps.get(0).getCompensation().run();
            return SagaResult.failed("saga-2", "ERRAND_ORDER_CREATE", "CREATE_PAYMENT_ORDER", "failed");
        });

        SagaResult result = saga.createErrandOrderWithPayment("user-1", 3, BigDecimal.ONE, "description");

        assertFalse(result.isSuccess());
        assertNotNull(captured[0]);
        // BUG-16配套修复: 补偿不再把待支付订单误标为 REFUNDING(3)(原 setPayState(3) 注释写"已取消"
        // 与 PayState 枚举冲突)，PayState 无 CANCELLED 值，仅记录不落错误状态
        verify(paymentService, never()).updateById(any(PayRecord.class));
        verify(errandService).updateErrandStatus("errand-2", ErrandOrderState.CANCELLED.getCode());
    }

    @Test
    void paymentCompletedSagaRunsFulfillmentAndCompensationBranches() {
        ErrandOrderSaga saga = newSaga();
        ErrandOrder order = new ErrandOrder().setId("errand-3").setOrderPayNumber("pay-3");
        when(errandService.getOne(any(), eq(false))).thenReturn(order);
        when(orchestrator.execute(anyString(), anyList())).thenAnswer(invocation -> {
            List<SagaStep> steps = invocation.getArgument(1);
            steps.forEach(step -> {
                step.getAction().run();
                if (step.getCompensation() != null) step.getCompensation().run();
            });
            return SagaResult.success("saga-3", "PAYMENT_COMPLETED_FULFILL");
        });

        assertTrue(saga.handlePaymentCompleted("pay-3", "user-1", "clockin").isSuccess());
        verify(errandService).updateErrandStatus("errand-3", ErrandOrderState.PAID.getCode());
        verify(errandService).updateErrandStatus("errand-3", ErrandOrderState.EXCEPTION.getCode());

        when(errandService.getOne(any(), eq(false))).thenReturn(null);
        assertTrue(saga.handlePaymentCompleted("pay-missing", "user-1", "other").isSuccess());
    }

    private ErrandOrderSaga newSaga() {
        ErrandOrderSaga saga = new ErrandOrderSaga();
        ReflectionTestUtils.setField(saga, "sagaOrchestrator", orchestrator);
        ReflectionTestUtils.setField(saga, "errandOrderService", errandService);
        ReflectionTestUtils.setField(saga, "paymentService", paymentService);
        return saga;
    }
}
