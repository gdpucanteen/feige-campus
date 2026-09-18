package com.feige.v2.platform.port;

/**
 * 一次取令牌的裁决。
 *
 * <p>{@code retryAfterSeconds} 是实现方按补充速率算出的"下一个令牌什么时候够"，
 * 交付层必须原样写进 429 的 {@code Retry-After} 响应头——让客户端按服务端的节流器重试，
 * 而不是自己瞎猜间隔把重试风暴变成第二次限流事件。
 *
 * @param allowed           是否放行本次请求
 * @param retryAfterSeconds 拒绝时建议的等待秒数（恒 {@code >= 1}，避免 0 秒重试循环）
 */
public record RateLimitDecision(boolean allowed, long retryAfterSeconds) {

    public static RateLimitDecision allow() {
        return new RateLimitDecision(true, 0);
    }

    public static RateLimitDecision reject(long retryAfterSeconds) {
        return new RateLimitDecision(false, Math.max(1, retryAfterSeconds));
    }
}
