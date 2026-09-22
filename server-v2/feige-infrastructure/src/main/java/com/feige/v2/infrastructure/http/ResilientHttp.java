package com.feige.v2.infrastructure.http;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import com.feige.v2.infrastructure.observability.AdapterMetrics;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;

/**
 * 供应商 HTTP 调用的统一韧性执行器：有限重试 + 指数退避 + 抖动 + 熔断 + 指标。
 *
 * <p>主执行文档 P0-2 整改第 2 条的落点：所有适配器共用这一个执行器，而不是各自手搓
 * 重试循环——超时、重试、熔断口径只在一处定义，供应商错误映射由各适配器传入
 * {@link ErrorPolicy} 表达。三条规则：
 * <ul>
 *   <li><b>只重试"换个时刻会好"的失败</b>：连接失败/超时/限流/5xx；4xx（参数、鉴权、不存在）
 *       要么原样返回、要么经 {@link ErrorPolicy#translate} 立即翻译，重投一万次也不会变好；</li>
 *   <li><b>指数退避 + 全量抖动</b>：避免供应商抖动时重试形成整齐的谐波；</li>
 *   <li><b>熔断覆盖传输故障与可重试状态</b>：连接失败与 429/5xx 都在熔断器内抛出并计入失败率
 *       ——供应商持续不可用（不管表现为断连还是 5xx）最终都以 {@link CircuitOpenException}
 *       快速失败，而不是靠重试封顶硬扛；业务 4xx 翻译发生在熔断器之外，不会把熔断器推向打开。</li>
 * </ul>
 *
 * <p>状态转换全部由 {@link CircuitBreaker#executeSupplier} 记账（手动调
 * {@code onSuccess/onError} 会与它重复计数）；进入执行器的只有"传输层异常"这一种失败，
 * 业务 4xx 翻译发生在熔断器之外，不会把熔断器推向打开。
 */
public final class ResilientHttp {

    /** 供应商错误策略：哪些状态码可重试、终局失败如何翻译成业务异常。 */
    public interface ErrorPolicy {

        Set<Integer> retryStatuses();

        /** @return null 表示不翻译，响应原样交回调用方。 */
        RuntimeException translate(HttpTransport.Response response);
    }

    /** 熔断打开期间的快速失败：调用方映射为"供应商暂不可用"（可重试）。 */
    public static final class CircuitOpenException extends IllegalStateException {
        public CircuitOpenException(String message) {
            super(message);
        }
    }

    private static final int DEFAULT_MAX_ATTEMPTS = 3;
    private static final Duration DEFAULT_BACKOFF_BASE = Duration.ofMillis(200);
    private static final Duration DEFAULT_BACKOFF_MAX = Duration.ofSeconds(2);

    private final HttpTransport transport;
    private final CircuitBreaker circuitBreaker;
    private final AdapterMetrics metrics;
    private final int maxAttempts;
    private final Duration backoffBase;
    private final Duration backoffMax;

    public ResilientHttp(HttpTransport transport, String componentName, AdapterMetrics metrics) {
        this(transport, componentName, metrics, DEFAULT_MAX_ATTEMPTS, DEFAULT_BACKOFF_BASE, DEFAULT_BACKOFF_MAX);
    }

    public ResilientHttp(HttpTransport transport, String componentName, AdapterMetrics metrics,
                         int maxAttempts, Duration backoffBase, Duration backoffMax) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts 必须 >= 1");
        }
        this.maxAttempts = maxAttempts;
        this.backoffBase = Objects.requireNonNull(backoffBase, "backoffBase");
        this.backoffMax = Objects.requireNonNull(backoffMax, "backoffMax");
        this.circuitBreaker = CircuitBreaker.of("v2-adapter-" + componentName, CircuitBreakerConfig.custom()
                .slidingWindowSize(10)
                .minimumNumberOfCalls(5)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .permittedNumberOfCallsInHalfOpenState(3)
                .recordExceptions(TransientHttpException.class, RetryableStatusException.class)
                .build());
    }

    /** 请求执行；无 4xx 翻译需求时 {@code policy} 传 null。 */
    public HttpTransport.Response call(String operation, HttpTransport.Request request, ErrorPolicy policy) {
        long startedAt = System.nanoTime();
        IOException lastTransient = null;
        int lastRetryableStatus = 0;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            HttpTransport.Response response;
            try {
                response = circuitBreaker.executeSupplier(() -> {
                    try {
                        HttpTransport.Response received = transport.send(request);
                        // 可重试状态在熔断器内判定：供应商持续不可用必须计入失败率，
                        // 否则"连吃 5xx"永远只被重试封顶，熔断器形同虚设
                        if (policy != null && policy.retryStatuses().contains(received.status())) {
                            throw new RetryableStatusException(received.status());
                        }
                        return received;
                    } catch (IOException ex) {
                        throw new TransientHttpException(ex);
                    }
                });
            } catch (CallNotPermittedException open) {
                metrics.onCall(circuitBreaker.getName(), operation, "circuit_open", elapsedMs(startedAt));
                throw new CircuitOpenException(
                        "供应商熔断打开，快速失败: " + circuitBreaker.getName() + ":" + operation);
            } catch (RetryableStatusException statusFailure) {
                metrics.onCall(circuitBreaker.getName(), operation, attempt < maxAttempts ? "retry" : "fail",
                        elapsedMs(startedAt));
                lastRetryableStatus = statusFailure.status();
                if (attempt >= maxAttempts) {
                    break;
                }
                sleepWithBackoff(attempt);
                continue;
            } catch (TransientHttpException ex) {
                metrics.onCall(circuitBreaker.getName(), operation, attempt < maxAttempts ? "retry" : "fail",
                        elapsedMs(startedAt));
                lastTransient = ex.cause();
                if (attempt >= maxAttempts) {
                    break;
                }
                sleepWithBackoff(attempt);
                continue;
            }
            if (policy != null) {
                RuntimeException mapped = policy.translate(response);
                if (mapped != null) {
                    metrics.onCall(circuitBreaker.getName(), operation, "fail", elapsedMs(startedAt));
                    throw mapped;
                }
            }
            metrics.onCall(circuitBreaker.getName(), operation, "ok", elapsedMs(startedAt));
            return response;
        }
        if (lastRetryableStatus > 0) {
            throw new UncheckedIOException(
                    "供应商持续返回可重试状态 " + lastRetryableStatus + "（已尝试 " + maxAttempts + " 次）: " + operation,
                    lastTransient != null ? lastTransient : new IOException(operation));
        }
        throw new UncheckedIOException("供应商调用失败（已尝试 " + maxAttempts + " 次）: " + operation, lastTransient);
    }

    private void sleepWithBackoff(int attempt) {
        long ceiling = Math.min(backoffMax.toMillis(), backoffBase.toMillis() * (1L << (attempt - 1)));
        long sleep = (long) (ThreadLocalRandom.current().nextDouble(0.5d, 1.0d) * ceiling);
        try {
            Thread.sleep(Math.max(1, sleep));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("退避等待被中断", ex);
        }
    }

    private static long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000L;
    }

    /** IOException 的运行时包装：熔断器按失败计（recordExceptions 命中），循环里还原原因。 */
    private static final class TransientHttpException extends RuntimeException {

        private TransientHttpException(IOException cause) {
            super(cause);
        }

        private IOException cause() {
            return (IOException) getCause();
        }
    }

    /** 供应商返回可重试状态（429/5xx）的运行时包装：同样计入熔断失败率。 */
    private static final class RetryableStatusException extends RuntimeException {

        private final int status;

        private RetryableStatusException(int status) {
            super("供应商可重试状态 " + status);
            this.status = status;
        }

        private int status() {
            return status;
        }
    }
}
