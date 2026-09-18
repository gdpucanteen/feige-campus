package com.feige.v2.contracts.idempotency;

import java.util.regex.Pattern;

/**
 * 客户端提交的幂等键（{@code Idempotency-Key} 头）。
 *
 * <p>作用域 = 操作者 + 业务动作 + 键值；同一键值配不同请求体必须拒绝，
 * 数据库层以唯一索引兜底，Redis 只做热点加速，不作为永久事实。
 */
public record IdempotencyKey(String value) {

    private static final Pattern ALLOWED = Pattern.compile("[A-Za-z0-9_-]{8,64}");

    public IdempotencyKey {
        if (value == null || !ALLOWED.matcher(value).matches()) {
            throw new IllegalArgumentException("幂等键必须是 8~64 位的字母/数字/-/_");
        }
    }

    public static IdempotencyKey of(String value) {
        return new IdempotencyKey(value);
    }

    public String scopedTo(Object actorId, String action) {
        return actorId + ":" + action + ":" + value;
    }
}
