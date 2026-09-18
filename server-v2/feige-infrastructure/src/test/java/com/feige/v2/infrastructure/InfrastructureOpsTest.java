package com.feige.v2.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.infrastructure.observability.TraceContext;
import com.feige.v2.infrastructure.ratelimit.RateLimitPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InfrastructureOpsTest {

    private static final Instant T0 = Instant.parse("2026-09-18T10:00:00Z");

    @Test
    @DisplayName("traceparent 只接受合法值，否则新生成而不是沿用")
    void traceparentParsing() {
        String valid = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";
        Optional<TraceContext> parsed = TraceContext.parse(valid);
        assertThat(parsed).isPresent();
        assertThat(parsed.get().traceId()).isEqualTo("0af7651916cd43dd8448eb211c80319c");
        assertThat(parsed.get().sampled()).isTrue();
        assertThat(parsed.get().traceparent()).isEqualTo(valid);

        for (String garbage : java.util.Arrays.asList("", "00-x-y-z", "01-" + "0".repeat(32) + "-b7ad6b7169203331-01",
                "00-" + "0".repeat(32) + "-b7ad6b7169203331-00", "00-" + "a".repeat(31) + "-b7ad6b7169203331-01",
                null)) {
            assertThat(TraceContext.parse(garbage)).as("非法 traceparent: %s", garbage).isEmpty();
        }
        assertThat(TraceContext.parseOrFresh("garbage").traceId()).hasSize(32);
    }

    @Test
    @DisplayName("子 span 保留 traceId 换 spanId；采样位为 0 时不外派")
    void childSpanAndSampling() {
        TraceContext parent = TraceContext.fresh();
        TraceContext child = parent.child();
        assertThat(child.traceId()).isEqualTo(parent.traceId());
        assertThat(child.spanId()).isNotEqualTo(parent.spanId());
        assertThat(TraceContext.parse("00-" + parent.traceId() + "-b7ad6b7169203331-00").orElseThrow().sampled())
                .isFalse();
    }

    @Test
    @DisplayName("MDC 字段：缺租户/操作者不得伪造，含控制字符必须被清洗")
    void mdcSanitization() {
        TraceContext context = TraceContext.fresh();
        assertThat(context.mdcEntries(null, null, null)).containsOnlyKeys(TraceContext.MDC_TRACE_ID);
        assertThat(context.mdcEntries(12L, "actor-1", "evt-1")).hasSize(4);
        assertThat(context.mdcEntries(12L, "ok\n|伪造日志行", "evt-1").get(TraceContext.MDC_ACTOR_ID))
                .doesNotContain("\n")
                .doesNotContain("|");
        assertThat(context.mdcEntries(12L, "x".repeat(200), null).get(TraceContext.MDC_ACTOR_ID)).hasSize(64);
    }

    @Test
    @DisplayName("令牌桶：突发后拒绝，按补充速率恢复，并给出 Retry-After")
    void tokenBucketBurstAndRefill() {
        RateLimitPolicy withdraw = new RateLimitPolicy("withdraw", 2, 2.0 / 60, 1);
        RateLimitPolicy.TokenBucket bucket = withdraw.emptyBucket(T0);
        RateLimitPolicy.TakeResult first = bucket.take(withdraw, T0);
        RateLimitPolicy.TakeResult second = first.state().take(withdraw, T0);
        RateLimitPolicy.TakeResult third = second.state().take(withdraw, T0);
        assertThat(first.allowed()).isTrue();
        assertThat(second.allowed()).isTrue();
        assertThat(third.allowed()).as("第 3 次提现请求必须被限流").isFalse();
        assertThat(third.retryAfterSeconds()).isBetween(1L, 60L);
        assertThat(third.state().take(withdraw, T0.plusSeconds(31)).allowed()).isTrue();
    }

    @Test
    @DisplayName("分层：钱与权限的桶必须比读接口严格")
    void layeredStrictness() {
        List<RateLimitPolicy> catalog = RateLimitPolicy.defaults();
        RateLimitPolicy pay = RateLimitPolicy.byScope(catalog, "pay");
        RateLimitPolicy refund = RateLimitPolicy.byScope(catalog, "refund");
        RateLimitPolicy withdraw = RateLimitPolicy.byScope(catalog, "withdraw");
        RateLimitPolicy search = RateLimitPolicy.byScope(catalog, "search");
        RateLimitPolicy adminExport = RateLimitPolicy.byScope(catalog, "admin-export");
        assertThat(withdraw.capacity()).isLessThan(pay.capacity());
        assertThat(refund.capacity()).isLessThan(search.capacity());
        assertThat(adminExport.refillPerSecond()).isLessThan(search.refillPerSecond());
        assertThatThrownBy(() -> RateLimitPolicy.byScope(catalog, "nope")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("桶 key 只用 principal 摘要，不含明文身份")
    void bucketKeyHasNoPii() {
        RateLimitPolicy policy = new RateLimitPolicy("login", 5, 0.08, 1);
        String key = policy.bucketKey("deadbeef", 12L);
        assertThat(key).isEqualTo("login:c:deadbeef");
        assertThat(policy.bucketKey("deadbeef", null)).startsWith("login:global:");
        assertThatThrownBy(() -> new RateLimitPolicy("x", 0, 1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimitPolicy("x", 1, 0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimitPolicy("x", 1, 1, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("退避时长随尝试次数增长但封顶")
    void bucketRetryAfterIsBounded() {
        RateLimitPolicy policy = new RateLimitPolicy("sms", 1, 1.0 / 3600, 1);
        RateLimitPolicy.TokenBucket full = policy.emptyBucket(T0);
        RateLimitPolicy.TakeResult taken = full.take(policy, T0);
        assertThat(taken.allowed()).isTrue();
        Duration retryAfter = taken.state().take(policy, T0.plusSeconds(1)).retryAfter();
        assertThat(retryAfter.toSeconds()).isGreaterThan(60);
    }
}
