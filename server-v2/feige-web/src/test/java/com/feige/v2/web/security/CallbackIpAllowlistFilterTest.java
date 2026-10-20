package com.feige.v2.web.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/**
 * 支付/渠道回调应用层来源 IP 白名单（R-13）：fail-closed 语义 + 路径规范化 + 认证前注册序。
 *
 * <p>旧行为复现基线：没有本过滤器时，未配置白名单的回调请求会直接进入回调处理器
 * （只靠供应商验签）；这里断言"未配置 = 一律 403"，把"没有白名单"从 fail-open 改成 fail-closed。
 */
@DisplayName("回调来源 IP 白名单过滤器")
class CallbackIpAllowlistFilterTest {

    private static final String CALLBACK = "/api/v2/callbacks/wechat/pay";

    @Test
    @DisplayName("未配置白名单 = fail-closed：回调一律 403 ACCESS_DENIED，且不进后续链")
    void unconfiguredIsFailClosed() throws Exception {
        for (String config : new String[] {null, "", "   ", ","}) {
            AtomicBoolean chained = new AtomicBoolean();
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter(config).doFilter(request(CALLBACK, "127.0.0.1"), response, chain(chained));

            assertThat(response.getStatus()).as("config=%s 时回调必须被拒", config).isEqualTo(403);
            assertThat(chained).isFalse();
            assertThat(response.getContentAsString()).contains("ACCESS_DENIED")
                    .contains("白名单未配置");
        }
    }

    @Test
    @DisplayName("显式注入 127.0.0.1 后本机回调放行；非回调路径不查白名单")
    void allowsExplicitLoopbackOnlyForCallbacks() throws Exception {
        AtomicBoolean chained = new AtomicBoolean();
        filter("127.0.0.1").doFilter(request(CALLBACK, "127.0.0.1"),
                new MockHttpServletResponse(), chain(chained));
        assertThat(chained).as("显式配置的回环地址必须放行（测试/本机联调唯一入口）").isTrue();

        chained.set(false);
        filter("").doFilter(request("/api/v2/contents", "10.1.2.3"),
                new MockHttpServletResponse(), chain(chained));
        assertThat(chained).as("非回调路径零开销直接放行，不受白名单未配置影响").isTrue();
    }

    @Test
    @DisplayName("白名单外来源 403；CIDR 网段按前缀命中；IPv4-mapped IPv6 归一后命中原网段")
    void matchesSingleIpAndCidr() throws Exception {
        assertDenied(filter("203.0.113.7"), "203.0.113.8");
        assertAllowed(filter("203.0.113.0/24"), "203.0.113.7");
        assertDenied(filter("203.0.113.0/24"), "198.51.100.7");
        assertAllowed(filter("203.0.113.0/24"), "::ffff:203.0.113.7");
        assertAllowed(filter("::1/128"), "::1");
        assertDenied(filter("::1/128"), "127.0.0.1");
    }

    @Test
    @DisplayName("矩阵参数/百分号编码的回调形状不能绕过白名单（按规范化路径判定）")
    void encodedCallbackShapesCannotBypass() throws Exception {
        for (String uri : new String[] {
                "/api/v2/callbacks;x/wechat/pay",
                "/api/v2/%63allbacks/wechat/pay",
                "/api/v2//callbacks/wechat/pay"}) {
            AtomicBoolean chained = new AtomicBoolean();
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter("203.0.113.0/24").doFilter(request(uri, "198.51.100.9"), response, chain(chained));
            assertThat(response.getStatus()).as("%s 必须按回调路径拒绝", uri).isEqualTo(403);
            assertThat(chained).as("%s 不得绕过白名单", uri).isFalse();
        }
    }

    @Test
    @DisplayName("配置写错在启动期响：非法 IP/CIDR 直接构造失败，不能静默少放行一段")
    void invalidConfigurationFailsFast() {
        assertThatThrownBy(() -> filter("not-an-ip")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> filter("10.0.0.0/33")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> filter("1.2.3.4/")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("注册序必须在认证过滤器之前（SecurityFilterChain -100 之前）")
    void registeredBeforeAuthentication() {
        assertThat(CallbackIpAllowlistFilter.ORDER)
                .isLessThan(org.springframework.boot.security.autoconfigure.web.servlet
                        .SecurityFilterProperties.DEFAULT_FILTER_ORDER);
    }

    private static CallbackIpAllowlistFilter filter(String config) {
        return new CallbackIpAllowlistFilter(config, new JsonMapper());
    }

    private static void assertAllowed(CallbackIpAllowlistFilter filter, String remoteAddr) throws Exception {
        AtomicBoolean chained = new AtomicBoolean();
        filter.doFilter(request(CALLBACK, remoteAddr), new MockHttpServletResponse(), chain(chained));
        assertThat(chained).as("ip=%s 应命中白名单", remoteAddr).isTrue();
    }

    private static void assertDenied(CallbackIpAllowlistFilter filter, String remoteAddr) throws Exception {
        AtomicBoolean chained = new AtomicBoolean();
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request(CALLBACK, remoteAddr), response, chain(chained));
        assertThat(response.getStatus()).as("ip=%s 应被拒", remoteAddr).isEqualTo(403);
        assertThat(chained).isFalse();
    }

    private static MockHttpServletRequest request(String uri, String remoteAddr) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.setRequestURI(uri);
        request.setRemoteAddr(remoteAddr);
        return request;
    }

    private static FilterChain chain(AtomicBoolean invoked) {
        return (req, res) -> invoked.set(true);
    }
}
