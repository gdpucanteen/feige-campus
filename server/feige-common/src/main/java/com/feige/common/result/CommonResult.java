package com.feige.common.result;

import lombok.Data;
import java.io.Serializable;

/**
 * 统一响应结果封装
 * 替代旧系统中的CommonResult，统一格式
 */
@Data
public class CommonResult<T> implements Serializable {

    private int code;
    private String message;
    private T data;
    private long timestamp;

    private CommonResult() {
        this.timestamp = System.currentTimeMillis();
    }

    public static <T> CommonResult<T> ok() {
        return ok(null);
    }

    public static <T> CommonResult<T> ok(T data) {
        CommonResult<T> result = new CommonResult<>();
        result.setCode(200);
        result.setMessage("success");
        result.setData(data);
        return result;
    }

    public static <T> CommonResult<T> ok(T data, String message) {
        CommonResult<T> result = new CommonResult<>();
        result.setCode(200);
        result.setMessage(message);
        result.setData(data);
        return result;
    }

    public static <T> CommonResult<T> fail(int code, String message) {
        CommonResult<T> result = new CommonResult<>();
        result.setCode(code);
        result.setMessage(message);
        return result;
    }

    public static <T> CommonResult<T> fail(ErrorCode errorCode) {
        return fail(errorCode.getCode(), errorCode.getMessage());
    }

    public static <T> CommonResult<T> fail(ErrorCode errorCode, String message) {
        return fail(errorCode.getCode(), message);
    }

    // === 兼容方法 — 旧代码可能使用 success/error 方法名 ===

    /**
     * @deprecated 请使用 ok() 替代
     */
    @Deprecated
    public static <T> CommonResult<T> success() {
        return ok();
    }

    /**
     * @deprecated 请使用 ok(T data) 替代
     */
    @Deprecated
    public static <T> CommonResult<T> success(T data) {
        return ok(data);
    }

    /**
     * @deprecated 请使用 fail(int code, String message) 替代
     */
    @Deprecated
    public static <T> CommonResult<T> error(int code, String message) {
        return fail(code, message);
    }

    public boolean isSuccess() {
        return this.code == 200;
    }
}
