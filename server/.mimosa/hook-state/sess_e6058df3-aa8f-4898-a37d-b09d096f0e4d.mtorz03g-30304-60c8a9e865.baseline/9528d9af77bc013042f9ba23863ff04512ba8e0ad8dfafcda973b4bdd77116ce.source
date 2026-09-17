package com.feige.service.saga;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Saga 事务执行结果
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SagaResult {
    private String sagaId;
    private String sagaName;
    private boolean success;
    private String failedStep;
    private String errorMessage;

    public static SagaResult success(String sagaId, String sagaName) {
        return SagaResult.builder()
            .sagaId(sagaId)
            .sagaName(sagaName)
            .success(true)
            .build();
    }

    public static SagaResult failed(String sagaId, String sagaName, String failedStep, String errorMessage) {
        return SagaResult.builder()
            .sagaId(sagaId)
            .sagaName(sagaName)
            .success(false)
            .failedStep(failedStep)
            .errorMessage(errorMessage)
            .build();
    }
}
