package com.feige.v2.kernel.error;

import java.util.Objects;

/** 领域与应用层唯一异常类型：必须携带稳定错误码，禁止抛裸 {@code RuntimeException}。 */
public class V2Exception extends RuntimeException {

    private final ErrorCode errorCode;
    private final String detail;

    public V2Exception(ErrorCode errorCode, String detail) {
        super(detail == null || detail.isBlank() ? errorCode.message() : detail);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
        this.detail = detail == null || detail.isBlank() ? errorCode.message() : detail;
    }

    public V2Exception(ErrorCode errorCode, String detail, Throwable cause) {
        super(detail == null || detail.isBlank() ? errorCode.message() : detail, cause);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
        this.detail = detail == null || detail.isBlank() ? errorCode.message() : detail;
    }

    public ErrorCode errorCode() {
        return errorCode;
    }

    public String detail() {
        return detail;
    }

    public int httpStatus() {
        return errorCode.httpStatus();
    }

    public boolean retryable() {
        return errorCode.retryable();
    }
}
