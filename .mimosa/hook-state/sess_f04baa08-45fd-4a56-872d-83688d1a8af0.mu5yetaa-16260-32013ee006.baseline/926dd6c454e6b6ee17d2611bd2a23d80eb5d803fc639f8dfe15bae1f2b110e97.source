package com.feige.service.saga;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Saga 事务步骤定义
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SagaStep {
    private String name;
    private Runnable action;
    private Runnable compensation;

    public static SagaStep of(String name, Runnable action) {
        return SagaStep.builder().name(name).action(action).build();
    }

    public static SagaStep of(String name, Runnable action, Runnable compensation) {
        return SagaStep.builder().name(name).action(action).compensation(compensation).build();
    }
}
