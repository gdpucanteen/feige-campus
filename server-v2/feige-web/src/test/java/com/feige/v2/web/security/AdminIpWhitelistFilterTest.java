package com.feige.v2.web.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import com.feige.v2.web.config.AdminIpWhitelistProperties;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/**
 * 管理后台 IP 白名单过滤器：路径前缀判定与拒绝信封。
 *
 * <p>重点回归：白名单前缀必须按"与 MVC 路由同一坐标"的规范化路径判断。容器会解码百分号并剥掉
 * 矩阵参数（{@code /api/v2/admin;x/...} 仍路由到 admin），只看原始 URI 会让这些形状整段跳过白名单。
 */
@DisplayName("管理后台 IP 白名单过滤器")
class AdminIpWhitelistFilterTest {

    private static final AdminIpWhitelistProperties.Matcher ONLY_LAN =
            AdminIpWhitelistProperties.Matcher.parse(List.of("10.0.0.0/8"));

    @Test
    @DisplayName("非白名单 IP 访问 /api/v2/admin/** → 403 ACCESS_DENIED 信封且不进链")
    void deniesOutsideWhitelist() throws Exception {
        AtomicBoolean chained = new AtomicBoolean();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter().doFilter(request("GET", "/api/v2/admin/security/policy", "127.0.0.1"), response, chain(chained));

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(chained).isFalse();
        assertThat(response.getContentAsString()).contains("ACCESS_DENIED");
    }

    @Test
    @DisplayName("白名单内 IP 放行；非 admin 路径不查白名单")
    void allowsWhitelistedAndNonAdminPaths() throws Exception {
        AtomicBoolean chained = new AtomicBoolean();
        filter().doFilter(request("GET", "/api/v2/admin/security/policy", "10.1.2.3"),
                new MockHttpServletResponse(), chain(chained));
        assertThat(chained).isTrue();

        chained.set(false);
        filter().doFilter(request("GET", "/api/v2/content/1", "127.0.0.1"),
                new MockHttpServletResponse(), chain(chained));
        assertThat(chained).isTrue();
    }

    @Test
    @DisplayName("矩阵参数 / 百分号编码形状不能绕过白名单")
    void encodedAdminShapesCannotBypassWhitelist() throws Exception {
        for (String uri : List.of("/api/v2/admin;x/security/policy", "/api/v2/%61dmin/security/policy")) {
            AtomicBoolean chained = new AtomicBoolean();
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter().doFilter(request("PUT", uri, "127.0.0.1"), response, chain(chained));
            assertThat(response.getStatus()).as("%s 必须按 admin 路径拒绝", uri).isEqualTo(403);
            assertThat(chained).as("%s 不得跳过白名单", uri).isFalse();
        }
    }

    @Test
    @DisplayName("require=true 且 matcher 不可用（读库失败/空表无快照）→ 403 fail-closed，不进链")
    void failClosedWhenMatcherUnavailableAndRequired() throws Exception {
        AtomicBoolean chained = new AtomicBoolean();
        MockHttpServletResponse response = new MockHttpServletResponse();
        AdminIpWhitelistFilter filter = new AdminIpWhitelistFilter(() -> {
            throw new IllegalStateException("admin_ip_whitelist 读库失败且无可用缓存（fail-closed）");
        }, new JsonMapper(), true);

        filter.doFilter(request("GET", "/api/v2/admin/security/policy", "10.1.2.3"), response, chain(chained));

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(chained).isFalse();
        assertThat(response.getContentAsString()).contains("ACCESS_DENIED").contains("fail-closed");
    }

    @Test
    @DisplayName("require=false（旧语义）：matcher 不可用按 EMPTY 放行，可用性优先")
    void legacyModeFailsOpenWhenMatcherUnavailable() throws Exception {
        AtomicBoolean chained = new AtomicBoolean();
        AdminIpWhitelistFilter filter = new AdminIpWhitelistFilter(() -> {
            throw new IllegalStateException("db down");
        }, new JsonMapper(), false);

        filter.doFilter(request("GET", "/api/v2/admin/security/policy", "203.0.113.9"),
                new MockHttpServletResponse(), chain(chained));

        assertThat(chained).isTrue();
    }

    private static AdminIpWhitelistFilter filter() {
        return new AdminIpWhitelistFilter(() -> ONLY_LAN, new JsonMapper());
    }

    private static MockHttpServletRequest request(String method, String uri, String remoteAddr) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setRequestURI(uri);
        request.setRemoteAddr(remoteAddr);
        return request;
    }

    private static FilterChain chain(AtomicBoolean invoked) {
        return (req, res) -> invoked.set(true);
    }
}
