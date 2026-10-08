package com.feige.v2.bootstrap.load;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import tools.jackson.databind.JsonNode;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 闭环压测台架（W8-2）：固定并发 + 固定总请求数，逐次记录延迟与状态码，产出分位数与吞吐。
 *
 * <p>为什么自己写而不上 k6/JMeter：这里要测的不是"外部世界打进来多快"，而是
 * <b>同一条业务事实在并发下会不会被写坏</b>（幂等键、CAS 租约、唯一键、账本余额），
 * 断言必须能读到数据库真实行数；外部压测工具只看 HTTP，做不到这一层。
 * 反过来"公网视角的容量评估"本类明确不承诺——环境口径写在
 * {@code docs/architecture-v2/PERFORMANCE-BASELINE.md}。
 *
 * <p>三条设计约束：
 * <ul>
 *   <li><b>同一起跑线</b>：所有工作线程在同一个 {@link CountDownLatch} 上等齐后一起发压，
 *       否则"100 并发"退化成"100 次错峰串行"，竞态根本没被压出来；</li>
 *   <li><b>失败不吞</b>：非 2xx 与异常都计入 outcome 并按码归类——竞态的表征常常就是一小撮
 *       409/500，平均掉等于没测；</li>
 *   <li><b>延迟是完整往返</b>：含连接池等待与排队（这正是要盯的口径），单位微秒。</li>
 * </ul>
 */
public final class V2LoadHarness {

    /** 一次请求：返回 HTTP 状态码；抛异常记为 {@code EX:<简名>}。 */
    public interface Call {
        int invoke(int iteration) throws Exception;
    }

    /**
     * 一个场景的产出。
     *
     * @param outcomes      状态码（或异常标记）→ 次数
     * @param latencyMicros 已升序排序的逐次往返延迟
     */
    public record LoadResult(String scenario, int total, int concurrency, long wallMillis,
                             Map<String, Integer> outcomes, long[] latencyMicros) {

        public int okCount() {
            return outcomes.entrySet().stream()
                    .filter(entry -> entry.getKey().startsWith("2"))
                    .mapToInt(Map.Entry::getValue).sum();
        }

        public int failureCount() {
            return total - okCount();
        }

        public double requestsPerSecond() {
            return wallMillis <= 0 ? 0 : total * 1000.0 / wallMillis;
        }

        /** 最近秩分位数：样本量小的时候比插值更诚实。 */
        public long percentile(double fraction) {
            if (latencyMicros.length == 0) {
                return 0;
            }
            int index = (int) Math.ceil(fraction * latencyMicros.length) - 1;
            return latencyMicros[Math.clamp(index, 0, latencyMicros.length - 1)];
        }

        public long p50Micros() {
            return percentile(0.50);
        }

        public long p95Micros() {
            return percentile(0.95);
        }

        public long p99Micros() {
            return percentile(0.99);
        }

        public long maxMicros() {
            return latencyMicros.length == 0 ? 0 : latencyMicros[latencyMicros.length - 1];
        }

        /** 一行摘要：跑完直接抄进基线文档，避免"数字在日志里、结论靠手抄"。 */
        public String summary() {
            return String.format("%s | n=%d ok=%d fail=%d 并发=%d P50=%.1fms P95=%.1fms P99=%.1fms "
                            + "max=%.1fms 吞吐=%.1f rps 墙钟=%dms 分布=%s",
                    scenario, total, okCount(), failureCount(), concurrency,
                    ms(p50Micros()), ms(p95Micros()), ms(p99Micros()), ms(maxMicros()),
                    requestsPerSecond(), wallMillis, new java.util.TreeMap<>(outcomes));
        }

        public ObjectNode toJson(JsonMapper mapper) {
            ObjectNode node = mapper.createObjectNode();
            node.put("scenario", scenario);
            node.put("total", total);
            node.put("concurrency", concurrency);
            node.put("wallMillis", wallMillis);
            node.put("ok", okCount());
            node.put("failed", failureCount());
            node.put("p50Ms", Math.round(p50Micros() / 100.0) / 10.0);
            node.put("p95Ms", Math.round(p95Micros() / 100.0) / 10.0);
            node.put("p99Ms", Math.round(p99Micros() / 100.0) / 10.0);
            node.put("maxMs", Math.round(maxMicros() / 100.0) / 10.0);
            node.put("requestsPerSecond", Math.round(requestsPerSecond() * 10) / 10.0);
            node.set("outcomes", mapper.valueToTree(new java.util.TreeMap<>(outcomes)));
            return node;
        }

        private static double ms(long micros) {
            return Math.round(micros / 100.0) / 10.0;
        }
    }

    private final int warmupRequests;

    public V2LoadHarness(int warmupRequests) {
        this.warmupRequests = Math.max(0, warmupRequests);
    }

    /**
     * 发压。
     *
     * @param concurrency 同时在飞的请求数（虚拟线程；真实瓶颈在下游连接池，正是要测的东西）
     * @param total       总请求数，按全局游标分给各线程
     */
    public LoadResult run(String scenario, int concurrency, int total, Call call) {
        for (int index = 0; index < warmupRequests; index++) {
            try {
                call.invoke(-1 - index);
            } catch (Exception warmupFailure) {
                // 预热失败不计入统计：它只负责叫醒 JIT、连接池与 Redis/DB 首连；
                // 真实失败由正式轮次的 outcome 分布负责暴露。
            }
        }

        long[] latencies = new long[total];
        AtomicLong cursor = new AtomicLong();
        Map<String, Integer> outcomes = new ConcurrentHashMap<>();
        List<Throwable> unexpected = java.util.Collections.synchronizedList(new ArrayList<>());
        CountDownLatch ready = new CountDownLatch(concurrency);
        CountDownLatch go = new CountDownLatch(1);

        long wallStart = System.nanoTime();
        ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
        for (int worker = 0; worker < concurrency; worker++) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    go.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
                for (int iteration = (int) cursor.getAndIncrement(); iteration < total;
                     iteration = (int) cursor.getAndIncrement()) {
                    long start = System.nanoTime();
                    String outcome;
                    try {
                        outcome = String.valueOf(call.invoke(iteration));
                    } catch (Exception failure) {
                        outcome = "EX:" + failure.getClass().getSimpleName();
                        unexpected.add(failure);
                    }
                    latencies[iteration] = (System.nanoTime() - start) / 1_000;
                    outcomes.merge(outcome, 1, Integer::sum);
                }
            });
        }
        awaitQuietly(ready);
        go.countDown();          // 起跑线：所有线程同一瞬间放开
        pool.shutdown();
        try {
            if (!pool.awaitTermination(15, TimeUnit.MINUTES)) {
                pool.shutdownNow();
                throw new IllegalStateException("压测线程池 15 分钟未收工，放弃等待（线程泄漏本身也是结论）");
            }
        } catch (InterruptedException interrupted) {
            pool.shutdownNow();
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
        long wallMillis = (System.nanoTime() - wallStart) / 1_000_000;

        if (!unexpected.isEmpty()) {
            // 台架异常不静默：打印前 3 条到 stdout，让 surefire 报告里能看到堆栈来源
            unexpected.stream().limit(3).forEach(failure ->
                    System.out.println("[load] " + scenario + " 台架捕获异常: " + failure));
        }
        long[] sorted = Arrays.copyOf(latencies, total);
        Arrays.sort(sorted);
        return new LoadResult(scenario, total, concurrency, wallMillis, new LinkedHashMap<>(outcomes), sorted);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            if (!latch.await(60, TimeUnit.SECONDS)) {
                throw new IllegalStateException("工作线程没能在 60s 内全部就位，起跑线不成立");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    /**
     * 场景结果落到 JSON 报告（同一文件多次运行 = 追加合并），供基线文档逐项核对。
     *
     * <p>报告路径靠 {@code -Dv2.load.report=<file>} 显式指定；没指定就不写文件——
     * 默认跑法不在工作树里留产物。
     */
    public static void appendToReport(JsonMapper mapper, LoadResult result, String environmentNote) {
        String path = System.getProperty("v2.load.report");
        if (path == null || path.isBlank()) {
            return;
        }
        try {
            Path file = Path.of(path);
            Files.createDirectories(file.toAbsolutePath().getParent());
            ObjectNode root = Files.isReadable(file) && file.toFile().length() > 0
                    ? asObject(mapper.readTree(file.toFile()))
                    : mapper.createObjectNode();
            root.put("environment", environmentNote);
            root.put("recordedAt", java.time.Instant.now().toString());
            ArrayNode runs = root.withArray("runs");
            runs.add(result.toJson(mapper));
            Files.writeString(file, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root));
        } catch (java.io.IOException | tools.jackson.core.JacksonException ex) {
            throw new IllegalStateException("压测报告写入失败: " + path, ex);
        }
    }

    private static ObjectNode asObject(JsonNode node) {
        return node instanceof ObjectNode object ? object : new JsonMapper().createObjectNode();
    }
}
