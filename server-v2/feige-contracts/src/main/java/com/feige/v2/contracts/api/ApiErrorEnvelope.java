package com.feige.v2.contracts.api;

import java.util.Map;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 统一错误响应体。客户端只需依赖 {@code code} 与 {@code number} 做分支，
 * {@code message} 允许随文案调整；成功响应不使用本结构包裹（HTTP 状态码即语义）。
 */
public record ApiErrorEnvelope(
        String code,
        int number,
        int httpStatus,
        String message,
        String traceId,
        boolean retryable,
        Map<String, Object> details) {

    public ApiErrorEnvelope {
        details = details == null ? Map.of() : Map.copyOf(details);
    }

    public static ApiErrorEnvelope of(ErrorCode errorCode, String detail, String traceId) {
        return new ApiErrorEnvelope(errorCode.code(), errorCode.number(), errorCode.httpStatus(),
                detail == null || detail.isBlank() ? errorCode.message() : detail,
                traceId, errorCode.retryable(), Map.of());
    }

    public static ApiErrorEnvelope of(ErrorCode errorCode, String detail, String traceId, Map<String, Object> details) {
        return new ApiErrorEnvelope(errorCode.code(), errorCode.number(), errorCode.httpStatus(),
                detail == null || detail.isBlank() ? errorCode.message() : detail,
                traceId, errorCode.retryable(), details);
    }
}
