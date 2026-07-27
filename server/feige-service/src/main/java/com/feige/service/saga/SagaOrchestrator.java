package com.feige.service.saga;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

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

    /**
     * 执行 Saga 事务
     *
     * @param steps Saga 步骤列表 (按执行顺序)
     * @return Saga 执行结果
     */
    public SagaResult execute(String sagaName, List<SagaStep> steps) {
        String sagaId = UUID.randomUUID().toString();
        log.info("Saga 事务开始: sagaId={} | name={} | steps={}", sagaId, sagaName, steps.size());

        List<SagaStep> completedSteps = new ArrayList<>();

        for (int i = 0; i < steps.size(); i++) {
            SagaStep step = steps.get(i);
            try {
                log.info("Saga 步骤执行 [{}/{}]: {} | sagaId={}", i + 1, steps.size(), step.getName(), sagaId);
                step.getAction().run();
                completedSteps.add(step);
                log.info("Saga 步骤成功: {} | sagaId={}", step.getName(), sagaId);
            } catch (Exception e) {
                log.error("Saga 步骤失败: {} | sagaId={} | error={}", step.getName(), sagaId, e.getMessage(), e);
                // 执行补偿事务 (逆序)
                compensate(sagaId, completedSteps);
                return SagaResult.failed(sagaId, sagaName, step.getName(), e.getMessage());
            }
        }

        log.info("Saga 事务完成: sagaId={} | name={}", sagaId, sagaName);
        return SagaResult.success(sagaId, sagaName);
    }

    /**
     * 执行补偿事务 (逆序执行已完成步骤的补偿操作)
     */
    private void compensate(String sagaId, List<SagaStep> completedSteps) {
        log.warn("Saga 开始补偿: sagaId={} | compensateSteps={}", sagaId, completedSteps.size());
        for (int i = completedSteps.size() - 1; i >= 0; i--) {
            SagaStep step = completedSteps.get(i);
            if (step.getCompensation() != null) {
                try {
                    log.info("Saga 补偿执行: {} | sagaId={}", step.getName(), sagaId);
                    step.getCompensation().run();
                    log.info("Saga 补偿成功: {} | sagaId={}", step.getName(), sagaId);
                } catch (Exception e) {
                    log.error("Saga 补偿失败: {} | sagaId={} | error={}", step.getName(), sagaId, e.getMessage(), e);
                    // 补偿失败记录告警, 需人工介入
                    // 发送到死信队列
                    rabbitTemplate.convertAndSend("feige.dlx.exchange", "#",
                        "Saga 补偿失败: sagaId=" + sagaId + " step=" + step.getName() + " error=" + e.getMessage());
                }
            }
        }
        log.warn("Saga 补偿完成: sagaId={}", sagaId);
    }
}
