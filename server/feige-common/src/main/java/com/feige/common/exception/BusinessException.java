package com.feige.common.exception;

import com.feige.common.result.ErrorCode;
import lombok.Getter;

/**
 * 业务异常 — 替代旧系统中直接返回错误码的混乱做法
 * <p>
 * i18n: 持有 ErrorCode 引用, GlobalExceptionHandler 可通过 messageKey 翻译。
 */
@Getter
public class BusinessException extends RuntimeException {

    private final int code;
    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.code = errorCode.getCode();
        this.errorCode = errorCode;
    }

    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.code = errorCode.getCode();
        this.errorCode = errorCode;
    }

    public BusinessException(int code, String message) {
        super(message);
        this.code = code;
        this.errorCode = ErrorCode.fromCode(code);
    }

    // E9修复: 添加带cause参数的构造函数，保留原始异常调用栈
    public BusinessException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.code = errorCode.getCode();
        this.errorCode = errorCode;
    }

    public BusinessException(int code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.errorCode = ErrorCode.fromCode(code);
    }
}
