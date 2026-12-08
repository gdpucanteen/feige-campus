package com.feige.v2.web.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.error.TraceIdFilter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 发布闸门与 trace 关联（附录B Task 5 / Task 13 的交付层部分）。
 *
 * <p>这些分支必须在无容器的情况下确定性地跑：它们决定了"旧客户端能不能进来"和
 * "停写窗口到底拦住了谁"，出错时表现是生产事故而不是单测红灯。
 */
class GatewayGateAndTraceFilterTest {

    private final JsonMapper mapper = new JsonMapper();

    // ------------------------------------------------------------------ trace

    @Test
    @DisplayName("traceparent 合法时取其 trace-id，并回写 X-Feige-Trace-Id")
    void adoptsW3cTraceId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v2/auth/login");
        request.addHeader("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        MockHttpServletResponse response = new MockHttpServletResponse();

        new TraceIdFilter().doFilter(request, response, new MockFilterChain());

        assertThat(response.getHeader(TraceIdFilter.HEADER)).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(TraceIdFilter.of(request)).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
    }

    @Test
    @DisplayName("畸形 traceparent 与自带控制字符的自定义头一律丢弃并重新生成")
    void rejectsUntraceableHeaders() throws Exception {
        assertThat(TraceIdFilter.traceIdFromTraceparent("00-short-00f067aa0ba902b7-01")).isNull();
        assertThat(TraceIdFilter.traceIdFromTraceparent(null)).isNull();

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v2/auth/login");
        request.addHeader(TraceIdFilter.HEADER, "evil\n[FAKE] log line");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new TraceIdFilter().doFilter(request, response, new MockFilterChain());

        assertThat(response.getHeader(TraceIdFilter.HEADER))
                .as("注入字符不得进入响应头")
                .doesNotContain("\n").hasSize(32);
    }

    // ------------------------------------------------------------------ 版本闸门

    @Test
    @DisplayName("低于下限的客户端拿 426 + CLIENT_UPGRADE_REQUIRED，请求不进入业务")
    void blocksLegacyClients() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v2/content/feed");
        request.addHeader(V2GatewayGateFilter.CLIENT_VERSION_HEADER, "1.9.9");
        MockHttpServletResponse response = new MockHttpServletResponse();
        CountingChain chain = new CountingChain();

        gate("2.0.0", false).doFilter(request, response, chain);

        assertThat(chain.entered).isZero();
        assertThat(response.getStatus()).isEqualTo(ErrorCode.CLIENT_UPGRADE_REQUIRED.httpStatus()).isEqualTo(426);
        assertThat(body(response).get("code").asText()).isEqualTo("CLIENT_UPGRADE_REQUIRED");
        assertThat(body(response).get("traceId").asText()).isNotBlank();
    }

    @Test
    @DisplayName("缺版本头按旧客户端处理；等版本与带后缀的版本放行")
    void versionGateIsStrictButPragmatic() throws Exception {
        for (String allowed : List.of("2.0.0", "2.0.0-beta.3", "2.1.0", "10.0.0")) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v2/content/feed");
            request.addHeader(V2GatewayGateFilter.CLIENT_VERSION_HEADER, allowed);
            CountingChain chain = new CountingChain();
            gate("2.0.0", false).doFilter(request, new MockHttpServletResponse(), chain);
            assertThat(chain.entered).as("%s 应当放行", allowed).isEqualTo(1);
        }

        MockHttpServletRequest anonymous = new MockHttpServletRequest("GET", "/api/v2/content/feed");
        CountingChain chain = new CountingChain();
        gate("2.0.0", false).doFilter(anonymous, new MockHttpServletResponse(), chain);
        assertThat(chain.entered).as("不声明版本的客户端无法证明自己能说 V2 协议").isZero();
    }

    @Test
    @DisplayName("数字段而非字典序：10.0.0 必须高于 2.0.0")
    void comparesVersionsNumerically() {
        assertThat(V2GatewayGateFilter.compare("10.0.0", "2.0.0")).isPositive();
        assertThat(V2GatewayGateFilter.compare("2.0", "2.0.0")).isZero();
        assertThat(V2GatewayGateFilter.compare("2.0.1", "2.0.2")).isNegative();
    }

    // ------------------------------------------------------------------ 停写闸门

    @Test
    @DisplayName("停写窗口：读请求放行，写请求 503 WRITE_FROZEN 且可重试")
    void freezeKeepsReadsAlive() throws Exception {
        MockHttpServletRequest read = new MockHttpServletRequest("GET", "/api/v2/content/feed");
        read.addHeader(V2GatewayGateFilter.CLIENT_VERSION_HEADER, "2.0.0");
        CountingChain readChain = new CountingChain();
        gate("2.0.0", true).doFilter(read, new MockHttpServletResponse(), readChain);
        assertThat(readChain.entered).isEqualTo(1);

        MockHttpServletRequest write = new MockHttpServletRequest("POST", "/api/v2/content/publish");
        write.addHeader(V2GatewayGateFilter.CLIENT_VERSION_HEADER, "2.0.0");
        MockHttpServletResponse response = new MockHttpServletResponse();
        CountingChain writeChain = new CountingChain();
        gate("2.0.0", true).doFilter(write, response, writeChain);

        assertThat(writeChain.entered).isZero();
        assertThat(response.getStatus()).isEqualTo(503);
        JsonNode envelope = body(response);
        assertThat(envelope.get("code").asText()).isEqualTo("WRITE_FROZEN");
        assertThat(envelope.get("retryable").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("支付回调在停写与版本闸门下都豁免：渠道通知不能拒收")
    void callbacksAreAlwaysAccepted() throws Exception {
        MockHttpServletRequest callback = new MockHttpServletRequest("POST", "/api/v2/callbacks/wechat/pay");
        MockHttpServletResponse response = new MockHttpServletResponse();
        CountingChain chain = new CountingChain();

        gate("2.0.0", true).doFilter(callback, response, chain);

        assertThat(chain.entered).as("回调被拒会让已付款项无处归属，只能人工补账").isEqualTo(1);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("探针与指标端点不受闸门影响：K8s liveness/readiness 与 ServiceMonitor 都不带任何头")
    void healthIsExempt() throws Exception {
        // 豁免集必须取生产缺省值：曾经在这里手写一份 List.of(...)，结果生产缺省漏掉 /actuator/
        // 也照样绿，而真实进程一启动，探针全部 426/401。
        for (String probe : List.of("/api/v2/health/ready", "/actuator/health", "/actuator/health/liveness",
                "/actuator/health/readiness", "/actuator/prometheus")) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", probe);
            CountingChain chain = new CountingChain();
            gate("2.0.0", true).doFilter(request, new MockHttpServletResponse(), chain);
            assertThat(chain.entered).as(probe + " 必须免闸门").isEqualTo(1);
        }

        List<String> publicPaths = new com.feige.v2.web.config.V2GatewayProperties(null, false, null, null, null)
                .publicPaths();
        for (String probe : List.of("/actuator/health", "/actuator/health/liveness", "/actuator/prometheus")) {
            assertThat(V2AuthenticationFilter.isPublicPath(publicPaths, probe))
                    .as(probe + " 必须免登录，否则探针拿到 401").isTrue();
        }
        // 业务面一个都不能被顺带放行（/actuator/ 是目录语义，结尾斜杠之外不成立）
        assertThat(V2AuthenticationFilter.isPublicPath(publicPaths, "/api/v2/contents")).isFalse();
        assertThat(V2AuthenticationFilter.isPublicPath(publicPaths, "/api/v2/admin/users")).isFalse();
        assertThat(V2AuthenticationFilter.isPublicPath(publicPaths, "/actuatorx/health")).isFalse();
        // 注：形如 /actuator/../api/v2/admin/users 的写法不由本匹配器负责——
        // 容器在派发前就会把 URI 规范化成 /api/v2/admin/users，那里仍然要登录。
    }

    @Test
    @DisplayName("公开集只按精确路径或目录前缀命中：/api/v2/auth 下需要登录的路由不得免验签")
    void publicPathsMatchExactlyOrByDirectory() {
        List<String> paths = new com.feige.v2.web.config.V2GatewayProperties(null, false, null, null, null).publicPaths();

        assertThat(V2AuthenticationFilter.isPublicPath(paths, "/api/v2/agreements")).isTrue();
        assertThat(V2AuthenticationFilter.isPublicPath(paths, "/api/v2/agreements-private")).isFalse();

        assertThat(V2AuthenticationFilter.isPublicPath(paths, "/api/v2/auth/login")).isTrue();
        assertThat(V2AuthenticationFilter.isPublicPath(paths, "/api/v2/auth/refresh")).isTrue();
        assertThat(V2AuthenticationFilter.isPublicPath(paths, "/api/v2/callbacks/wechat/pay"))
                .as("回调由验签保护，不由登录态保护").isTrue();

        assertThat(V2AuthenticationFilter.isPublicPath(paths, "/api/v2/auth/me")).as("当前身份").isFalse();
        assertThat(V2AuthenticationFilter.isPublicPath(paths, "/api/v2/auth/password")).as("改密").isFalse();
        assertThat(V2AuthenticationFilter.isPublicPath(paths, "/api/v2/auth/logout")).as("登出").isFalse();
        assertThat(V2AuthenticationFilter.isPublicPath(paths, "/api/v2/auth/sessions")).as("会话列表").isFalse();

        // 目录语义只在结尾斜杠时成立：否则 /api/v2/auth/loginX 这类兄弟路径会被顺带放行
        assertThat(V2AuthenticationFilter.isPublicPath(List.of("/api/v2/auth/login"), "/api/v2/auth/loginX")).isFalse();
        assertThat(V2AuthenticationFilter.isPublicPath(List.of("/api/v2/callbacks/"), "/api/v2/callbacks/x/y")).isTrue();
    }

    private V2GatewayGateFilter gate(String minimum, boolean frozen) {
        // 豁免集取生产缺省值：早先这里手写 List.of("/api/v2/callbacks/","/api/v2/health/")，
        // 生产缺省漏掉 /actuator/ 时测试照样绿，真实进程却把所有探针挡在 426/401。
        return new V2GatewayGateFilter(mapper, minimum, WriteGate.fromStartupConfig(frozen),
                new com.feige.v2.web.config.V2GatewayProperties(null, frozen, null, null, null).gateExemptPaths());
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        return mapper.readTree(new String(response.getContentAsByteArray(), StandardCharsets.UTF_8));
    }

    private static final class CountingChain extends MockFilterChain {
        private int entered;

        @Override
        public void doFilter(jakarta.servlet.ServletRequest request, jakarta.servlet.ServletResponse response) {
            entered++;
        }
    }
}
