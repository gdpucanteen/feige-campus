package com.feige.v2.bootstrap.load;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.feige.v2.bootstrap.e2e.V2EndToEndFixture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 性能基线（W8-2 第二层）：关键路径的 P50/P95/P99 与吞吐，落成可比对的数字。
 *
 * <p><b>口径先说死</b>，否则数字会被当成容量结论：闭环、单机、容器化 MySQL+Redis、
 * Docker Desktop on Windows、与测试台架同进程、JIT 只预热固定次数。它衡量的是
 * "同一份代码在同样环境里有没有变慢"，不是"生产能扛多少 QPS"。
 * 因此断言用的是<b>宽松的回归警戒线</b>（慢一个数量级才红），真实读数写进
 * {@code docs/architecture-v2/PERFORMANCE-BASELINE.md} 与 JSON 报告——
 * 把当前观测值钉成期望值，等于让一次正常的机器变慢变成门禁红灯。
 *
 * <p>报告需要显式开启：{@code -Dv2.load.report=<file>}（{@code scripts/v2/run-e2e-suite.mjs} 会带上）。
 */
@DisplayName("性能基线：读/写/缓存命中/登录的分位数与吞吐")
class V2PerformanceBaselineIT extends V2EndToEndFixture {

    /** 环境口径，写进 JSON 报告：换环境测出的数字不能直接横向比。 */
    private static final String ENVIRONMENT = "closed-loop, single host, Docker Desktop (Windows) + "
            + "Testcontainers mysql:8.4 / redis:7.4-alpine, same JVM as the test harness, "
            + "warmup: read=25/write=0, hikari pool=32; 不是生产容量结论";

    private final List<V2LoadHarness.LoadResult> results = new ArrayList<>();

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of(
                "feige.v2.payment.wechat.merchant-tenants[" + MERCHANT_ID + "]", String.valueOf(SCHOOL_A),
                "feige.v2.payment.wechat.tenant-merchants[" + SCHOOL_A + "]", MERCHANT_ID,
                "spring.datasource.hikari.maximum-pool-size", "32"));
    }

    @Test
    @DisplayName("读路径与写路径的延迟分位数落在警戒线内，并写入基线报告")
    void recordsLatencyPercentiles() {
        Session author = registerAndLogin(SCHOOL_A);
        String contentId = author.publishText("基线采样内容 " + randomHex(6));
        V2LoadHarness harness = new V2LoadHarness(25);

        // 1) 纯 HTTP + 过滤器链的下限：连业务都不进，用来把后面几行的"净成本"读出来
        report(harness.run("GET /actuator/health/readiness", 1, 200,
                iteration -> get("/actuator/health/readiness", null).status()));

        // 2) 内容详情：首轮未命中，其余全部命中真 Redis 缓存
        report(harness.run("GET /contents/{id} (cache hit)", 1, 200,
                iteration -> author.get("/api/v2/contents/" + contentId).status()));

        // 3) 列表：SQL 排序 + 游标编解码 + 视图映射
        report(harness.run("GET /contents?limit=20", 1, 200,
                iteration -> author.get("/api/v2/contents?limit=20").status()));

        // 4) 登录：BCrypt 校验是身份路径的成本大头，必须单列
        String phone = newPhone();
        register(phone, SCHOOL_A);
        report(harness.run("POST /auth/login (bcrypt)", 1, 50,
                iteration -> post("/api/v2/auth/login", null, newKey("login"), body()
                        .put("identifier", phone)
                        .put("credential", PASSWORD)
                        .put("deviceId", "dev-baseline")
                        .put("deviceFingerprint", "fp-baseline")
                        .put("captchaId", "it-perf-captcha-id-01")
                        .put("captchaCode", "0000")).status()));

        // 5) 写路径：发布一条动态（内容 + 事实投影 + outbox + 缓存写）
        report(harness.run("POST /contents", 1, 100,
                iteration -> post("/api/v2/contents", author.accessToken, newKey("perf"), body()
                        .put("kind", "POST")
                        .put("body", "基线写入 " + iteration + " " + randomHex(4))).status()));

        // 6) 吞吐：列表读 16 并发，看 rps 而不是单请求延迟
        report(harness.run("GET /contents?limit=20 @concurrency=16", 16, 200,
                iteration -> author.get("/api/v2/contents?limit=20").status()));

        // 充值是"订单 + 两张任务 + 幂等占有/完成 + 审计"的多写事务，单列一条
        Session payer = registerAndLoginWithWechatPayer(SCHOOL_A);
        report(harness.run("POST /wallet/top-up", 1, 60,
                iteration -> post("/api/v2/wallet/top-up", payer.accessToken, newKey("perf"), body()
                        .put("amountMinor", 1_000 + iteration)
                        .put("currency", "CNY").put("channel", "WECHAT")).status()));

        assertTripwires();
    }

    /**
     * 警戒线：只抓"数量级回归"。
     *
     * <p>刻意不断言 p50 的具体毫秒数——那会把基线测试变成"谁重新跑了一次就谁负责改期望值"。
     */
    private void assertTripwires() {
        assertThat(sample("POST /wallet/top-up").okCount())
                .as("充值基线采样期间应全部成单（分布=%s）", sample("POST /wallet/top-up").outcomes())
                .isEqualTo(60);
        assertThat(rps("GET /contents?limit=20 @concurrency=16"))
                .as("16 并发列表读吞吐（rps）=%s", sample("GET /contents?limit=20 @concurrency=16").summary())
                .isGreaterThan(5);
        assertThat(ms(sample("GET /contents/{id} (cache hit)").p95Micros()))
                .as("详情读 P95（缓存命中路径）ms").isLessThan(2_000.0);
        assertThat(ms(sample("POST /contents").p95Micros())).as("发布 P95 ms").isLessThan(4_000.0);
        assertThat(ms(sample("POST /auth/login (bcrypt)").p95Micros())).as("登录 P95 ms").isLessThan(4_000.0);
        // 探针端点没有业务成本，它变慢说明是环境/过滤器链层面的问题，值得单独喊出来
        assertThat(ms(sample("GET /actuator/health/readiness").p95Micros()))
                .as("无业务成本的探针 P95 ms").isLessThan(500.0);
    }

    private V2LoadHarness.LoadResult sample(String scenario) {
        return results.stream().filter(result -> result.scenario().equals(scenario)).findFirst()
                .orElseThrow(() -> new IllegalStateException("场景没有跑到: " + scenario + "（已收集 "
                        + results.stream().map(V2LoadHarness.LoadResult::scenario).toList() + "）"));
    }

    private double rps(String scenario) {
        return sample(scenario).requestsPerSecond();
    }

    private static double ms(long micros) {
        return micros / 1000.0;
    }

    private void report(V2LoadHarness.LoadResult result) {
        results.add(result);
        System.out.println("[baseline] " + result.summary());
        V2LoadHarness.appendToReport(json, result, ENVIRONMENT);
    }
}
