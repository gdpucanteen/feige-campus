package com.feige.v2.infrastructure.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.infrastructure.observability.AdapterMetrics;

/**
 * 韧性执行器的三条边界（P0-2 整改第 2 条的判据）：
 * 可重试失败有限重试 + 退避后成功；重试耗尽显式失败；熔断打开快速失败。
 */
class ResilientHttpTest {

    private static HttpTransport.Request request(String url) {
        return new HttpTransport.Request("GET", url, java.util.Map.of(), null,
                Duration.ofMillis(100), Duration.ofMillis(100));
    }

    /** 熔断断言需要干净的执行器：min 5 次调用、50% 失败率。 */
    private static ResilientHttp resilient(HttpTransport transport) {
        return new ResilientHttp(transport, "test", AdapterMetrics.noop());
    }

    @Test
    @DisplayName("5xx 在有限重试内恢复：返回成功响应且调用方无感")
    void retriesTransientStatusThenSucceeds() {
        AtomicInteger calls = new AtomicInteger();
        HttpTransport flaky = request -> {
            if (calls.incrementAndGet() <= 2) {
                return new HttpTransport.Response(503, java.util.Map.of(), new byte[0]);
            }
            return new HttpTransport.Response(200, java.util.Map.of(), "ok".getBytes());
        };
        HttpTransport.Response response = resilient(flaky).call("op", request("http://test/"), retryAll());
        assertThat(response.status()).isEqualTo(200);
        assertThat(calls.get()).isEqualTo(3);
    }

    @Test
    @DisplayName("重试耗尽：UncheckedIOException 显式失败，不再伪装成功")
    void exhaustsRetriesThenFails() {
        AtomicInteger calls = new AtomicInteger();
        HttpTransport always503 = request -> {
            calls.incrementAndGet();
            return new HttpTransport.Response(503, java.util.Map.of(), new byte[0]);
        };
        assertThatThrownBy(() -> resilient(always503).call("op", request("http://test/"), retryAll()))
                .isInstanceOf(java.io.UncheckedIOException.class);
        assertThat(calls.get()).isEqualTo(3);
    }

    @Test
    @DisplayName("4xx 不重试：原样交回调用方（业务错误码只有调用方能给）")
    void doesNotRetryClientErrors() {
        AtomicInteger calls = new AtomicInteger();
        HttpTransport rejects = request -> {
            calls.incrementAndGet();
            return new HttpTransport.Response(400, java.util.Map.of(), new byte[0]);
        };
        HttpTransport.Response response = resilient(rejects).call("op", request("http://test/"), retryAll());
        assertThat(response.status()).isEqualTo(400);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("ErrorPolicy.translate 命中：立即翻译，不进入重试循环")
    void translatesMappedStatusImmediately() {
        HttpTransport unauthorized = request -> new HttpTransport.Response(401, java.util.Map.of(), new byte[0]);
        ResilientHttp.ErrorPolicy policy = new ResilientHttp.ErrorPolicy() {
            @Override public Set<Integer> retryStatuses() {
                return Set.of(429, 500, 502, 503, 504);
            }

            @Override public RuntimeException translate(HttpTransport.Response response) {
                return response.status() == 401 ? new IllegalStateException("供应商拒绝凭证") : null;
            }
        };
        assertThatThrownBy(() -> resilient(unauthorized).call("op", request("http://test/"), policy))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("供应商拒绝凭证");
    }

    @Test
    @DisplayName("连续传输失败过半：熔断打开，快速失败而不是排队等超时")
    void opensCircuitAfterConsecutiveFailures() {
        HttpTransport unreachable = request -> {
            throw new IOException("connection refused");
        };
        ResilientHttp http = resilient(unreachable);
        // 持续失败下熔断在有限次内打开（min calls=5 + 失败率阈值），之后快速失败
        for (int attempt = 1; attempt <= 8; attempt++) {
            try {
                http.call("op", request("http://test/"), null);
                throw new AssertionError("持续失败下调用不应成功");
            } catch (ResilientHttp.CircuitOpenException expected) {
                assertThat(attempt).isLessThanOrEqualTo(8);
                return;
            } catch (java.io.UncheckedIOException stillProbing) {
                // 熔断阈值未到：继续失败直到打开
            }
        }
        throw new AssertionError("连续失败 8 次后熔断仍未打开");
    }

    @Test
    @DisplayName("持续 5xx 同样驱动熔断：失败率计入可重试状态，最终快速失败而不是硬扛")
    void opensCircuitAfterSustained5xx() {
        HttpTransport flaky = request -> new HttpTransport.Response(503, java.util.Map.of(), new byte[0]);
        ResilientHttp http = resilient(flaky);
        for (int attempt = 1; attempt <= 10; attempt++) {
            try {
                http.call("op", request("http://test/"), retryAll());
                throw new AssertionError("持续 503 下调用不应成功");
            } catch (ResilientHttp.CircuitOpenException expected) {
                assertThat(attempt).isLessThanOrEqualTo(10);
                return;
            } catch (java.io.UncheckedIOException retryBudgetSpent) {
                // 重试预算内被消耗：继续，直到失败率把熔断推向打开
            }
        }
        throw new AssertionError("持续 503 十次后熔断仍未打开");
    }

    @Test
    @DisplayName("退避重试的等待有上界：backoffMax 封顶，不至于指数爆炸")
    void backoffIsCapped() {
        ResilientHttp http = new ResilientHttp(request -> new HttpTransport.Response(500, java.util.Map.of(),
                new byte[0]), "test", AdapterMetrics.noop(), 3, Duration.ofMillis(1), Duration.ofMillis(2));
        long startedAt = System.nanoTime();
        assertThatThrownBy(() -> http.call("op", request("http://test/"), retryAll()))
                .isInstanceOf(java.io.UncheckedIOException.class);
        assertThat((System.nanoTime() - startedAt) / 1_000_000).isLessThan(1_000);
    }

    private static ResilientHttp.ErrorPolicy retryAll() {
        return new ResilientHttp.ErrorPolicy() {
            @Override public Set<Integer> retryStatuses() {
                return Set.of(429, 500, 502, 503, 504);
            }

            @Override public RuntimeException translate(HttpTransport.Response response) {
                return null;
            }
        };
    }
}
