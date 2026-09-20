package com.feige.v2.web.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.web.config.V2GatewayProperties;
import com.feige.v2.web.error.RestErrorHandler;
import com.feige.v2.web.security.V2GatewayGateFilter;
import com.feige.v2.web.security.WriteGate;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 三条已注册指标在 <b>Prometheus 侧到底叫什么</b>（台账 B-2；OBSERVABILITY.md 第 3 节契约）。
 *
 * <p>注册名不等于告警规则里的名字：点转下划线、计数器加 {@code _total}、直方图加
 * {@code _bucket/_count} 这些规则由导出器决定。本类用真的 {@link PrometheusMeterRegistry} 抓一次
 * 暴露文本，所以钉的是"告警规则那一行能不能匹配上"，不是"我猜导出器会怎么写"。
 * 门禁脚本里那条归一化规则也因此不是自造的：它必须与本类的实测结果一致。
 *
 * <p>这只是 B-2 的上半场。下半场是"其余指标的打点位置不在交付层"，
 * 逐名归属登记在 OBSERVABILITY.md 第 7 节与本轮证据第六节。
 */
class V2MetricExpositionTest {

    private final PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
    private final ObjectMapper mapper = new ObjectMapper();
    private final V2GatewayProperties gateway = new V2GatewayProperties(null, false, null, null, null);

    // feige_v2_write_frozen 的暴露名实测不在这个类里做：那个 @Bean 是包私有（仓库风格），
    // 跨包拿不到。由 web.config.V2WebConfigurationWiringTest 用同一个真导出器钉住。

    @Test
    @DisplayName("feige_v2_http_requests_total 用路径模板做 route：真实 URI 不得变成时间序列")
    void requestCounterUsesRouteTemplate() throws Exception {
        mockMvc().perform(get("/api/v2/__probe/0196f2a1111170008000000000000000"))
                .andExpect(status().isOk());

        String scraped = registry.scrape();
        assertThat(scraped)
                .as("route 必须是模板。写成实际 URI 会把每个订单号变成一个序列，"
                        + "指标端被自己的业务撑爆，分母也再不能跨路由相加")
                .contains("feige_v2_http_requests_total{")
                .contains("route=\"/api/v2/__probe/{id}\"");
        assertThat(scraped)
                .as("真实路径参数不得出现在暴露文本的任何位置")
                .doesNotContain("0196f2a1111170008000000000000000");
        assertThat(sample("feige_v2_http_requests_total")).isOne();
    }

    @Test
    @DisplayName("被闸门拒掉的请求也进分母，且带得上拒它的错误码")
    void rejectedRequestsStillCount() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new ProbeController())
                .setControllerAdvice(new RestErrorHandler())
                .addFilters(new V2MetricsFilter(registry),
                        new V2GatewayGateFilter(mapper, "2.0.0", WriteGate.fromStartupConfig(false),
                                gateway.gateExemptPaths()))
                .build();

        mockMvc.perform(get("/api/v2/__probe/1").header(V2GatewayGateFilter.CLIENT_VERSION_HEADER, "1.0.0"))
                .andExpect(status().is(426));

        assertThat(registry.scrape())
                .as("命中率类告警的分母必须含被拒请求，否则 426/429/451 会被算成没发生过")
                .contains("errorCode=\"CLIENT_UPGRADE_REQUIRED\"", "status=\"426\"");
    }

    @Test
    @DisplayName("未映射路径记成 UNMAPPED，不从分母里静默消失")
    void unmappedRequestsAreCountedToo() throws Exception {
        mockMvc().perform(get("/api/v2/__probe-not-there/at-all")).andExpect(status().isNotFound());

        assertThat(registry.scrape())
                .as("404 是「判据本身不存在」最常见的形状：VC-171 的 B 与 VC-175 的 B-1 都只表现为 404")
                .contains("route=\"" + V2MetricsFilter.UNMAPPED_ROUTE + "\"", "status=\"404\"");
    }

    @Test
    @DisplayName("业务错误码进 errorCode 标签：分子与分母来自同一次计数")
    void errorCodesRideTheSameSample() throws Exception {
        mockMvc().perform(get("/api/v2/__probe/denied")).andExpect(status().is(403));

        assertThat(registry.scrape())
                .contains("errorCode=\"" + ErrorCode.TENANT_MISMATCH.code() + "\"", "status=\"403\"");
    }

    // ------------------------------------------------------------------ 夹具

    private MockMvc mockMvc() {
        return MockMvcBuilders.standaloneSetup(new ProbeController())
                .setControllerAdvice(new RestErrorHandler())
                .addFilters(new V2MetricsFilter(registry))
                .build();
    }

    /** 取该指标第一条样本的值；名字对不上就抛，避免断言其实在测一条不存在的序列。 */
    private double sample(String expositionName) {
        String scraped = registry.scrape();
        for (String line : scraped.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith(expositionName + " ") || trimmed.startsWith(expositionName + "{")) {
                return Double.parseDouble(trimmed.substring(trimmed.lastIndexOf(' ') + 1));
            }
        }
        throw new AssertionError("暴露文本里没有 " + expositionName + " 这条序列。实际输出：\n" + scraped);
    }

    @RestController
    @RequestMapping("/api/v2/__probe")
    static final class ProbeController {

        @GetMapping("/{id}")
        String ok(@PathVariable String id) {
            return "ok";
        }

        @GetMapping("/denied")
        void denied() {
            throw new V2Exception(ErrorCode.TENANT_MISMATCH, "跨校访问");
        }
    }
}
