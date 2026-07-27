package com.feige.api.result;

import lombok.Data;

import java.io.Serializable;

/**
 * Feign 调用统一响应包装 — 与 CommonResult 兼容
 */
@Data
public class ApiResult<T> implements Serializable {
    private int code;
    private String message;
    private T data;
    private long timestamp;

    public static <T> ApiResult<T> ok(T data) {
        ApiResult<T> r = new ApiResult<>();
        r.code = 200;
        r.message = "success";
        r.data = data;
        r.timestamp = System.currentTimeMillis();
        return r;
    }

    public static <T> ApiResult<T> fail(int code, String message) {
        ApiResult<T> r = new ApiResult<>();
        r.code = code;
        r.message = message;
        r.timestamp = System.currentTimeMillis();
        return r;
    }

    public boolean isSuccess() {
        return this.code == 200;
    }
}
