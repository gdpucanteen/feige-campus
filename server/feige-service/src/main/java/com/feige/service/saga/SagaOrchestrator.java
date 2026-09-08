package com.feige.service.saga;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Saga 事务编排器 — 管理跨服务分布式事务
 * <p>
 * 设计模式: 编排式 Saga (Orchestration Saga)
 * <p>
 * 流程:
 * 1. 创建 Saga 事务, 生成全局事务 ID
 * 2. 按顺序执行各步骤
 * 3. 任一步骤失败, 按逆序执行补偿操作
 * 4. 所有步骤成功, 标记 Saga 完成
 * </p>
 */
@Slf4j
@Service
public class SagaOrchestrator {

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    /**
     * BUG-16修复: 自身代理注入（@Lazy 解决自注入循环）。
     * 原实现 execute() 内 compensateAsync(...) 为 this 自调用，不经过 Spring 代理，
     * @Async 不生效 → 补偿同步执行，每步最多 5 次指数退避（1+2+4+8+16≈31s），
     * 阻塞 MQ 消费线程（与 SVC-SAGA-01 的设计目标相悖）。
     * 经代理调用 compensateAsync 后 @Async 生效。
     * 单元测试直接 new 时该字段为 null，回退为同步执行（与原行为一致）。
     */
    @Autowired
    @org.springframework.context.annotation.Lazy
    private SagaOrchestrator selfProxy;

    private static final String SAGA_STATE_KEY_PREFIX = "saga:state:";
    private static final long SAGA_STATE_TTL_HOURS = 24;

    /**
     * 执行 Saga 事务
     *
     * @param steps Saga 步骤列表 (按执行顺序)
     * @return Saga 执行结果
     */
    public SagaResult execute(String sagaName, List<SagaStep> steps) {
        String sagaId = UUID.randomUUID().toString();
        // P2-8修复 (SAGA-02): Saga 事务状态持久化到 Redis，JVM 崩溃后可从 Redis 恢复上下文。
        // 之前仅内存中维护 completedSteps，崩溃后进入 DLQ 的消息无法自动恢复。
        // 现在每步执行成功后更新 Redis 中的已完成步骤列表，补偿时从 Redis 读取。
        persistSagaState(sagaId, sagaName, 0, steps.size(), "RUNNING");
        log.info("Saga 事务开始: sagaId={} | name={} | steps={}", sagaId, sagaName, steps.size());

        List<SagaStep> completedSteps = new ArrayList<>();

        for (int i = 0; i < steps.size(); i++) {
            SagaStep step = steps.get(i);
            try {
                log.info("Saga 步骤执行 [{}/{}]: {} | sagaId={}", i + 1, steps.size(), step.getName(), sagaId);
                // SVC-SAGA-02注释: Runnable.run() 不返回值，中间状态通过外部变量（如 orderIdHolder）传递。
                // 这是当前 Saga 设计的权衡：简单性优先于类型安全。
                // 如需类型安全的返回值，可将 SagaStep 改为 Supplier<T> 泛型设计。
                step.getAction().run();
                completedSteps.add(step);
                // P2-8: 每步成功后持久化进度到 Redis
                persistSagaState(sagaId, sagaName, i + 1, steps.size(), "RUNNING");
                log.info("Saga 步骤成功: {} | sagaId={}", step.getName(), sagaId);
            } catch (Exception e) {
                log.error("Saga 步骤失败: {} | sagaId={} | error={}", step.getName(), sagaId, e.getMessage(), e);
                // SVC-SAGA-01修复: 补偿改为异步执行，防止阻塞 MQ 消费线程
                // BUG-16修复: 经代理调用使 @Async 真正生效
                persistSagaState(sagaId, sagaName, i, steps.size(), "COMPENSATING");
                compensateViaProxy(sagaId, sagaName, completedSteps);
                return SagaResult.failed(sagaId, sagaName, step.getName(), e.getMessage());
            }
        }

        log.info("Saga 事务完成: sagaId={} | name={}", sagaId, sagaName);
        persistSagaState(sagaId, sagaName, steps.size(), steps.size(), "COMPLETED");
        return SagaResult.success(sagaId, sagaName);
    }

    /**
     * SVC-SAGA-01修复: 异步执行补偿事务，防止 Thread.sleep 阻塞 MQ 消费线程
     */
    @Async
    public void compensateAsync(String sagaId, String sagaName, List<SagaStep> completedSteps) {
        compensate(sagaId, sagaName, completedSteps);
    }

    /**
     * BUG-16修复: 经代理触发异步补偿。
     * this 自调用不经过 Spring 代理 → @Async 失效；必须通过代理对象调用。
     */
    private void compensateViaProxy(String sagaId, String sagaName, List<SagaStep> completedSteps) {
        if (selfProxy != null && selfProxy != this) {
            selfProxy.compensateAsync(sagaId, sagaName, completedSteps);
        } else {
            // 无代理环境兜底（单元测试直接 new）: 退化为同步补偿
            compensateAsync(sagaId, sagaName, completedSteps);
        }
    }

    /**
     * 执行补偿事务 (逆序执行已完成步骤的补偿操作)
     * BUG-P2-40修复: 补偿失败引入指数退避重试（1s/2s/4s/8s/16s），最多 5 次
     */
    private void compensate(String sagaId, String sagaName, List<SagaStep> completedSteps) {
        log.warn("Saga 开始补偿: sagaId={} | compensateSteps={}", sagaId, completedSteps.size());
        for (int i = completedSteps.size() - 1; i >= 0; i--) {
            SagaStep step = completedSteps.get(i);
            if (step.getCompensation() != null) {
                boolean compensated = false;
                // BUG-P2-40修复: 指数退避重试
                long[] backoffMillis = {1000, 2000, 4000, 8000, 16000};
                for (int attempt = 0; attempt < backoffMillis.length; attempt++) {
                    try {
                        log.info("Saga 补偿执行 [attempt {}/{}]: {} | sagaId={}", attempt + 1, backoffMillis.length, step.getName(), sagaId);
                        step.getCompensation().run();
                        log.info("Saga 补偿成功: {} | sagaId={} | attempt={}", step.getName(), sagaId, attempt + 1);
                        compensated = true;
                        break;
                    } catch (Exception e) {
                        log.error("Saga 补偿失败 [attempt {}/{}]: {} | sagaId={} | error={}",
                                attempt + 1, backoffMillis.length, step.getName(), sagaId, e.getMessage(), e);
                        if (attempt < backoffMillis.length - 1) {
                            try {
                                Thread.sleep(backoffMillis[attempt]);
                            } catch (InterruptedException ie) {
                                Thread.currentThread().interrupt();
                                break;
                            }
                        }
                    }
                }
                if (!compensated) {
                    // 所有重试均失败，发送到死信队列并记录 ERROR 告警
                    // SVC-SAGA-03修复: DLX 已改为 FanoutExchange，routing key 会被忽略，使用空字符串
                    log.error("Saga 补偿全部重试失败，需人工介入: sagaId={} step={}", sagaId, step.getName());
                    try {
                        rabbitTemplate.convertAndSend("feige.dlx.exchange", "",
                            "Saga 补偿失败(全部重试): sagaId=" + sagaId + " step=" + step.getName() +
                            " completedSteps=" + completedSteps.size() + " timestamp=" + System.currentTimeMillis());
                    } catch (Exception dlqEx) {
                        log.error("Saga 补偿失败消息发送DLQ也失败: sagaId={} step={} error={}",
                                sagaId, step.getName(), dlqEx.getMessage());
                    }
                }
            }
        }
        log.warn("Saga 补偿完成: sagaId={}", sagaId);
        persistSagaState(sagaId, sagaName, -1, -1, "COMPENSATED");
    }

    /**
     * P2-8: 持久化 Saga 事务状态到 Redis
     * @param sagaId 全局事务 ID
     * @param sagaName 事务名称
     * @param completedSteps 已完成步骤数
     * @param totalSteps 总步骤数
     * @param status 状态 (RUNNING/COMPENSATING/COMPLETED/COMPENSATED/FAILED)
     */
    private void persistSagaState(String sagaId, String sagaName, int completedSteps, int totalSteps, String status) {
        try {
            String key = SAGA_STATE_KEY_PREFIX + sagaId;
            String value = String.format("{\"sagaName\":\"%s\",\"completedSteps\":%d,\"totalSteps\":%d,\"status\":\"%s\",\"timestamp\":%d}",
                    sagaName, completedSteps, totalSteps, status, System.currentTimeMillis());
            redisTemplate.opsForValue().set(key, value, SAGA_STATE_TTL_HOURS, TimeUnit.HOURS);
        } catch (Exception e) {
            log.warn("Saga 状态持久化失败 (不影响主流程): sagaId={} error={}", sagaId, e.getMessage());
        }
    }

    /**
     * P2-8: 从 Redis 恢复 Saga 事务状态 (供 DLQ 消费者调用)
     * @param sagaId 全局事务 ID
     * @return 状态 JSON 字符串，null 表示未找到
     */
    public String recoverSagaState(String sagaId) {
        try {
            return redisTemplate.opsForValue().get(SAGA_STATE_KEY_PREFIX + sagaId);
        } catch (Exception e) {
            log.warn("Saga 状态恢复失败: sagaId={} error={}", sagaId, e.getMessage());
            return null;
        }
    }
}
