package com.feige.common.api.result;

import lombok.Data;

import java.io.Serializable;

/**
 * 内部 API 统一响应包装 — 与 CommonResult 兼容
 *
 * 架构瘦身: 从 feige-api 模块迁移至 feige-common，
 * 移除微服务 Feign 调用包装，单体架构直接使用。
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
