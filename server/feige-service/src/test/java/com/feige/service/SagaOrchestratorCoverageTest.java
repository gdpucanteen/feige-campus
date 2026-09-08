package com.feige.service;

import com.feige.service.saga.SagaOrchestrator;
import com.feige.service.saga.SagaResult;
import com.feige.service.saga.SagaStep;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * SagaOrchestrator 剩余缺口：execute 成功/失败补偿、compensate 重试与 DLQ、persist/recover 异常分支
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SagaOrchestratorCoverageTest {
    @Mock private RabbitTemplate rabbitTemplate;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> values;

    private SagaOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        orchestrator = new SagaOrchestrator();
        org.springframework.test.util.ReflectionTestUtils.setField(orchestrator, "rabbitTemplate", rabbitTemplate);
        org.springframework.test.util.ReflectionTestUtils.setField(orchestrator, "redisTemplate", redisTemplate);
        lenient().when(redisTemplate.opsForValue()).thenReturn(values);
    }

    private SagaStep step(String name, Runnable action, Runnable compensation) {
        return SagaStep.builder().name(name).action(action).compensation(compensation).build();
    }

    @Test
    void execute_successAllSteps() {
        final int[] ran = {0};
        SagaStep s1 = step("s1", () -> ran[0]++, null);
        SagaStep s2 = step("s2", () -> ran[0]++, null);
        SagaResult result = orchestrator.execute("test-saga", List.of(s1, s2));
        assertTrue(result.isSuccess());
        assertEquals(2, ran[0]);
        verify(values, atLeast(3)).set(anyString(), anyString(), anyLong(), any());
    }

    @Test
    void execute_stepFailureCompensates() {
        SagaStep s1 = step("s1", () -> {
        }, () -> {
        });
        SagaStep s2 = step("s2", () -> {
            throw new IllegalStateException("step2 boom");
        }, null);
        SagaResult result = orchestrator.execute("test-saga", List.of(s1, s2));
        assertFalse(result.isSuccess());
        assertEquals("s2", result.getFailedStep());
    }

    @Test
    void compensate_retriesThenDlqOnInterrupt() throws Exception {
        final int[] compensations = {0};
        // 第一步成功但补偿失败；第二步失败触发补偿（只补偿已完成步骤）
        SagaStep good = step("good", () -> {
        }, () -> {
            compensations[0]++;
            throw new IllegalStateException("comp fail");
        });
        SagaStep failing = step("bad", () -> {
            throw new IllegalStateException("boom");
        }, () -> {
        });

        // 在独立线程执行，首轮 sleep 期间 interrupt → 跳出重试 → 发 DLQ
        Thread worker = new Thread(() ->
                orchestrator.execute("test-saga", List.of(good, failing)));
        worker.start();
        Thread.sleep(200);
        worker.interrupt();
        worker.join(5000);
        assertEquals(1, compensations[0]);
        verify(rabbitTemplate).convertAndSend(eq("feige.dlx.exchange"), eq(""), anyString());
    }

    @Test
    void compensate_dlqSendFailsSwallowed() throws Exception {
        SagaStep good = step("good", () -> {
        }, () -> {
            throw new IllegalStateException("comp fail");
        });
        SagaStep failing = step("bad", () -> {
            throw new IllegalStateException("boom");
        }, () -> {
        });
        doThrow(new RuntimeException("rabbit down")).when(rabbitTemplate).convertAndSend(anyString(), anyString(), anyString());
        Thread worker = new Thread(() ->
                orchestrator.execute("test-saga", List.of(good, failing)));
        worker.start();
        Thread.sleep(200);
        worker.interrupt();
        worker.join(5000);
        verify(rabbitTemplate, atLeastOnce()).convertAndSend(anyString(), anyString(), anyString());
    }

    @Test
    void persistAndRecover_exceptionBranches() {
        doThrow(new RuntimeException("redis down")).when(values).set(anyString(), anyString(), anyLong(), any());
        SagaStep s1 = step("s1", () -> {
        }, null);
        orchestrator.execute("test-saga", List.of(s1));
        verify(values, atLeast(1)).set(anyString(), anyString(), anyLong(), any());

        // recover 正常
        when(values.get("saga:state:abc")).thenReturn("{\"status\":\"RUNNING\"}");
        assertEquals("{\"status\":\"RUNNING\"}", orchestrator.recoverSagaState("abc"));

        // recover 异常
        when(values.get("saga:state:def")).thenThrow(new RuntimeException("down"));
        assertNull(orchestrator.recoverSagaState("def"));
    }
}
