package com.feige.v2.infrastructure.ratelimit;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * 分层限流策略（附录 B Task 13）。
 *
 * <p>目的不是"挡住攻击"这么简单，而是让资金与管理类动作在弱网/重试风暴下不会被放大成重复请求；
 * 因此登录、短信、发帖、搜索、支付、退款、提现、管理操作各自独立分档，互不挤占。
 *
 * <p>算法是纯函数式令牌桶：状态由调用方（Redis 优先，{@code rate_limit_bucket} 表兜底）持有，
 * 本类不做 IO，因此可以在没有 Redis 的情况下穷举测试。
 */
public record RateLimitPolicy(String scope, int capacity, double refillPerSecond, int costPerRequest) {

    public RateLimitPolicy {
        Objects.requireNonNull(scope, "scope");
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity 必须 >= 1");
        }
        if (refillPerSecond <= 0) {
            throw new IllegalArgumentException("refillPerSecond 必须 > 0");
        }
        if (costPerRequest < 1) {
            throw new IllegalArgumentException("costPerRequest 必须 >= 1");
        }
    }

    /** 分层默认值：越靠近钱和权限，桶越小、补充越慢。 */
    public static List<RateLimitPolicy> defaults() {
        return List.of(
                new RateLimitPolicy("login", 5, 5.0 / 60, 1),
                new RateLimitPolicy("sms", 3, 3.0 / 60, 1),
                new RateLimitPolicy("student-verification", 5, 5.0 / 3600, 1),
                new RateLimitPolicy("publish", 10, 10.0 / 60, 1),
                new RateLimitPolicy("search", 60, 1.0, 1),
                new RateLimitPolicy("feed", 120, 2.0, 1),
                // 论坛互动档位（2026-10-12 补齐）：此前目录里没有 comment/reaction/report，
                // 运维即便想在 ratelimit.rules 里给评论/表态/举报挂档也"无档可挂"。
                // 只登记档位、不代注册规则——挂不挂、挂哪条仍是逐档位的运维灰度动作
                // （见 V2RateLimitProperties 关于"不允许升级版本顺手全站限流打开"的约束）。
                new RateLimitPolicy("comment", 20, 20.0 / 60, 1),
                new RateLimitPolicy("reaction", 60, 1.0, 1),
                new RateLimitPolicy("report", 10, 10.0 / 60, 1),
                new RateLimitPolicy("pay", 10, 10.0 / 60, 1),
                new RateLimitPolicy("refund", 5, 5.0 / 300, 1),
                new RateLimitPolicy("withdraw", 3, 3.0 / 600, 1),
                new RateLimitPolicy("admin-read", 120, 2.0, 1),
                new RateLimitPolicy("admin-write", 20, 20.0 / 60, 1),
                new RateLimitPolicy("admin-export", 2, 2.0 / 3600, 1),
                new RateLimitPolicy("ai", 20, 20.0 / 60, 1),
                new RateLimitPolicy("callback", 200, 5.0, 1));
    }

    public static RateLimitPolicy byScope(List<RateLimitPolicy> catalog, String scope) {
        return catalog.stream().filter(policy -> policy.scope().equals(scope)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未登记的限流档位: " + scope));
    }

    /** 桶 key 必须是 principal 的 HMAC，不能是手机号/IP 明文（PII 不得进日志与 key）。 */
    public String bucketKey(String principalHash, Long tenantId) {
        return scope + ":" + (tenantId == null ? "global" : Long.toHexString(tenantId)) + ":" + principalHash;
    }

    public TokenBucket emptyBucket(Instant now) {
        return new TokenBucket(capacity, refillPerSecond, capacity, now);
    }

    /**
     * 令牌桶状态。
     *
     * @param tokens 上次更新后可用令牌（可为小数，表示部分补充）
     */
    public record TokenBucket(int capacity, double refillPerSecond, double tokens, Instant updatedAt) {

        public TakeResult take(RateLimitPolicy policy, Instant now) {
            double elapsed = Math.max(0, Duration.between(updatedAt, now).toNanos() / 1_000_000_000.0);
            double refilled = Math.min(capacity, tokens + elapsed * refillPerSecond);
            if (refilled + 1e-9 < policy.costPerRequest()) {
                double missing = policy.costPerRequest() - refilled;
                long retrySeconds = (long) Math.ceil(missing / refillPerSecond);
                return new TakeResult(false, new TokenBucket(capacity, refillPerSecond, refilled, now),
                        Duration.ofSeconds(Math.max(1, retrySeconds)));
            }
            return new TakeResult(true,
                    new TokenBucket(capacity, refillPerSecond, refilled - policy.costPerRequest(), now),
                    Duration.ZERO);
        }
    }

    public record TakeResult(boolean allowed, TokenBucket state, Duration retryAfter) {

        /** 供 429 的 {@code Retry-After} 响应头使用。 */
        public long retryAfterSeconds() {
            return Math.max(1, retryAfter.toSeconds());
        }
    }
}
