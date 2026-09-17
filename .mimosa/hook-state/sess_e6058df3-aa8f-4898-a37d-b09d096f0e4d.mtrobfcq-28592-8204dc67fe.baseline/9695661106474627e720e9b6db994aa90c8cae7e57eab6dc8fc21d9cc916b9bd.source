package com.feige.service.saga;

import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.entity.PayRecord;
import com.feige.service.domain.payment.service.PaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Saga事务综合单元测试
 * 覆盖: SagaOrchestrator + SagaResult + SagaStep + ErrandOrderSaga
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Tag("unit")
class SagaTest {

    @Nested
    @DisplayName("SagaResult 执行结果")
    class SagaResultTest {

        @Test
        @DisplayName("success-正确设置字段")
        void success_correctFields() {
            SagaResult result = SagaResult.success("saga-001", "TEST_SAGA");
            assertEquals("saga-001", result.getSagaId());
            assertEquals("TEST_SAGA", result.getSagaName());
            assertTrue(result.isSuccess());
            assertNull(result.getFailedStep());
            assertNull(result.getErrorMessage());
        }

        @Test
        @DisplayName("failed-正确设置字段")
        void failed_correctFields() {
            SagaResult result = SagaResult.failed("saga-002", "TEST_SAGA", "STEP_1", "DB连接失败");
            assertEquals("saga-002", result.getSagaId());
            assertEquals("TEST_SAGA", result.getSagaName());
            assertFalse(result.isSuccess());
            assertEquals("STEP_1", result.getFailedStep());
            assertEquals("DB连接失败", result.getErrorMessage());
        }

        @Test
        @DisplayName("builder-正确构建")
        void builder_correctBuild() {
            SagaResult result = SagaResult.builder()
                    .sagaId("saga-003")
                    .sagaName("BUILDER_TEST")
                    .success(true)
                    .build();
            assertEquals("saga-003", result.getSagaId());
            assertTrue(result.isSuccess());
        }

        @Test
        @DisplayName("无参构造-默认值")
        void noArgsConstructor_defaultValues() {
            SagaResult result = new SagaResult();
            assertNull(result.getSagaId());
            assertFalse(result.isSuccess());
        }

        @Test
        @DisplayName("全参构造-正确设置")
        void allArgsConstructor_correctValues() {
            SagaResult result = new SagaResult("saga-004", "TEST", true, null, null);
            assertEquals("saga-004", result.getSagaId());
            assertTrue(result.isSuccess());
        }
    }

    @Nested
    @DisplayName("SagaStep 步骤定义")
    class SagaStepTest {

        @Test
        @DisplayName("of-name+action创建步骤")
        void of_nameAndAction_correctFields() {
            Runnable action = () -> {};
            SagaStep step = SagaStep.of("step1", action);
            assertEquals("step1", step.getName());
            assertSame(action, step.getAction());
            assertNull(step.getCompensation());
        }

        @Test
        @DisplayName("of-name+action+compensation创建步骤")
        void of_nameActionCompensation_correctFields() {
            Runnable action = () -> {};
            Runnable compensation = () -> {};
            SagaStep step = SagaStep.of("step1", action, compensation);
            assertEquals("step1", step.getName());
            assertSame(action, step.getAction());
            assertSame(compensation, step.getCompensation());
        }

        @Test
        @DisplayName("builder-正确构建")
        void builder_correctBuild() {
            Runnable action = () -> {};
            SagaStep step = SagaStep.builder().name("step2").action(action).build();
            assertEquals("step2", step.getName());
            assertSame(action, step.getAction());
        }

        @Test
        @DisplayName("无参构造-默认值")
        void noArgsConstructor_defaultValues() {
            SagaStep step = new SagaStep();
            assertNull(step.getName());
            assertNull(step.getAction());
            assertNull(step.getCompensation());
        }
    }

    @Nested
    @DisplayName("SagaOrchestrator 事务编排器")
    class SagaOrchestratorTest {

        @Mock private RabbitTemplate rabbitTemplate;
        @InjectMocks private SagaOrchestrator sagaOrchestrator;

        @Test
        @DisplayName("execute-所有步骤成功返回success")
        void execute_allStepsSuccess_returnsSuccess() {
            List<SagaStep> steps = List.of(
                    SagaStep.of("step1", () -> {}),
                    SagaStep.of("step2", () -> {})
            );

            SagaResult result = sagaOrchestrator.execute("TEST_SAGA", steps);
            assertTrue(result.isSuccess());
            assertNull(result.getFailedStep());
        }

        @Test
        @DisplayName("execute-单步成功返回success")
        void execute_singleStepSuccess_returnsSuccess() {
            List<SagaStep> steps = List.of(
                    SagaStep.of("step1", () -> {})
            );

            SagaResult result = sagaOrchestrator.execute("SINGLE_STEP", steps);
            assertTrue(result.isSuccess());
        }

        @Test
        @DisplayName("execute-步骤失败返回failed并执行补偿")
        void execute_stepFailed_returnsFailedAndCompensates() {
            List<Boolean> compensated = new ArrayList<>();
            List<SagaStep> steps = List.of(
                    SagaStep.of("step1", () -> {}, () -> compensated.add(true)),
                    SagaStep.of("step2", () -> { throw new RuntimeException("step2失败"); })
            );

            SagaResult result = sagaOrchestrator.execute("FAIL_SAGA", steps);
            assertFalse(result.isSuccess());
            assertEquals("step2", result.getFailedStep());
            assertEquals("step2失败", result.getErrorMessage());
            assertTrue(compensated.get(0)); // step1的补偿被执行
        }

        @Test
        @DisplayName("execute-空步骤列表返回success")
        void execute_emptySteps_returnsSuccess() {
            SagaResult result = sagaOrchestrator.execute("EMPTY_SAGA", List.of());
            assertTrue(result.isSuccess());
        }

        @Test
        @DisplayName("execute-补偿操作也失败时发送到死信队列")
        void execute_compensationFailed_sendsToDlq() {
            List<SagaStep> steps = List.of(
                    SagaStep.of("step1", () -> {}, () -> { throw new RuntimeException("补偿失败"); }),
                    SagaStep.of("step2", () -> { throw new RuntimeException("step2失败"); })
            );

            SagaResult result = sagaOrchestrator.execute("COMPENSATION_FAIL_SAGA", steps);
            assertFalse(result.isSuccess());
            // 死信队列消息发送验证 (SVC-SAGA-03: DLX 改为 FanoutExchange，routing key 为空字符串)
            verify(rabbitTemplate, atLeastOnce()).convertAndSend(eq("feige.dlx.exchange"), eq(""), anyString());
        }

        @Test
        @DisplayName("execute-步骤失败但无补偿操作时不执行补偿")
        void execute_stepFailedNoCompensation_noCompensation() {
            List<SagaStep> steps = List.of(
                    SagaStep.of("step1", () -> {}), // 无补偿
                    SagaStep.of("step2", () -> { throw new RuntimeException("失败"); })
            );

            SagaResult result = sagaOrchestrator.execute("NO_COMPENSATION_SAGA", steps);
            assertFalse(result.isSuccess());
            assertEquals("step2", result.getFailedStep());
        }

        @Test
        @DisplayName("execute-sagaId非null")
        void execute_sagaIdNotNull() {
            List<SagaStep> steps = List.of(SagaStep.of("step1", () -> {}));
            SagaResult result = sagaOrchestrator.execute("SAGA_ID_TEST", steps);
            assertNotNull(result.getSagaId());
        }
    }

    @Nested
    @DisplayName("ErrandOrderSaga 跑腿订单Saga")
    class ErrandOrderSagaTest {

        @Mock private SagaOrchestrator sagaOrchestrator;
        @Mock private ErrandOrderService errandOrderService;
        @Mock private PaymentService paymentService;
        @InjectMocks private ErrandOrderSaga errandOrderSaga;

        @Test
        @DisplayName("createErrandOrderWithPayment-成功返回SagaResult")
        void createErrandOrderWithPayment_success() {
            ErrandOrder order = new ErrandOrder();
            order.setId("order-001");
            when(errandOrderService.publishErrand(any())).thenReturn(order);
            when(errandOrderService.getById(anyString())).thenReturn(order);
            when(paymentService.save(any())).thenReturn(true);
            when(sagaOrchestrator.execute(anyString(), anyList())).thenReturn(SagaResult.success("saga-001", "ERRAND_ORDER_CREATE"));

            SagaResult result = errandOrderSaga.createErrandOrderWithPayment("user001", 1, new BigDecimal("10.00"), "test order");
            assertTrue(result.isSuccess());
        }

        @Test
        @DisplayName("createErrandOrderWithPayment-Saga编排器被调用")
        void createErrandOrderWithPayment_orchestratorCalled() {
            ErrandOrder order = new ErrandOrder();
            order.setId("order-001");
            when(errandOrderService.publishErrand(any())).thenReturn(order);
            when(errandOrderService.getById(anyString())).thenReturn(order);
            when(paymentService.save(any())).thenReturn(true);
            when(sagaOrchestrator.execute(anyString(), anyList())).thenReturn(SagaResult.success("saga-001", "ERRAND_ORDER_CREATE"));

            errandOrderSaga.createErrandOrderWithPayment("user001", 1, new BigDecimal("10.00"), "test order");
            verify(sagaOrchestrator).execute(eq("ERRAND_ORDER_CREATE"), anyList());
        }

        @Test
        @DisplayName("handlePaymentCompleted-成功返回SagaResult")
        void handlePaymentCompleted_success() {
            ErrandOrder order = new ErrandOrder();
            order.setId("order-001");
            order.setOrderPayNumber("pay-001");
            when(errandOrderService.getOne(any(), eq(false))).thenReturn(order);
            when(sagaOrchestrator.execute(anyString(), anyList())).thenReturn(SagaResult.success("saga-002", "PAYMENT_COMPLETED_FULFILL"));

            SagaResult result = errandOrderSaga.handlePaymentCompleted("pay-001", "user001", "errand");
            assertTrue(result.isSuccess());
        }

        @Test
        @DisplayName("handlePaymentCompleted-clockin类型也正确处理")
        void handlePaymentCompleted_clockinType() {
            when(errandOrderService.getOne(any(), eq(false))).thenReturn(null);
            when(sagaOrchestrator.execute(anyString(), anyList())).thenReturn(SagaResult.success("saga-003", "PAYMENT_COMPLETED_FULFILL"));

            SagaResult result = errandOrderSaga.handlePaymentCompleted("pay-002", "user001", "clockin");
            assertTrue(result.isSuccess());
        }
    }
}
