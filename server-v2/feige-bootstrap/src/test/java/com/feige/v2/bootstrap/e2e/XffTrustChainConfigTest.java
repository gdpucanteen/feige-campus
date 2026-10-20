package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * XFF 信任链回归（2026-10-18 审计修复的防回退测试）。
 *
 * <p>旧缺陷：`server.forward-headers-strategy: framework` 走 Spring 的
 * {@code ForwardedHeaderFilter}，它不校验可信代理、直接采信 X-Forwarded-For 最左值，
 * 客户端可伪造来源 IP（限流/审计/白名单同口径失守）；nginx 侧同时用
 * {@code $proxy_add_x_forwarded_for} 追加而非覆写。
 *
 * <p>修复后的两条不变量（本测试钉死；任何一条被改回去都会红）：
 * <ol>
 *   <li>后端配置必须是 {@code forward-headers-strategy: native}——由 Tomcat RemoteIpValve
 *       只对可信内网代理采信 XFF；</li>
 *   <li>所有反代入口必须把 {@code X-Forwarded-For} **覆写**为 {@code $remote_addr}
 *       （客户端自带 XFF 不透传）。</li>
 * </ol>
 *
 * <p>只读仓库真实配置/nginx 文件（不复制一份到测试里），避免"测试和线上是两份配置"。
 */
@DisplayName("XFF 信任链回归：native 策略 + nginx 覆写 $remote_addr")
class XffTrustChainConfigTest {

    private static final List<String> NGINX_ENTRY_FILES = List.of(
            "docker-v2/nginx/includes/proxy.inc",
            "docker-v2/nginx/nginx.conf",
            "docker-v2/nginx/conf.d/mini-h5.conf",
            "docker-v2/nginx/includes/h5-api-loopback.inc");

    @Test
    @DisplayName("后端必须使用 forward-headers-strategy: native（framework 会采信客户端伪造 XFF）")
    void backendUsesNativeForwardHeadersStrategy() throws IOException {
        String active = activeConfigurationLines(repoText("server-v2/feige-bootstrap/src/main/resources/application.yml"));

        assertThat(active)
                .as("Tomcat RemoteIpValve 才会校验可信代理；framework 的 ForwardedHeaderFilter 不校验")
                .contains("forward-headers-strategy: native");
        assertThat(active)
                .as("framework 策略可被客户端伪造来源 IP，禁止回退")
                .doesNotContain("forward-headers-strategy: framework");
    }

    @Test
    @DisplayName("所有反代入口都要把 X-Forwarded-For 覆写为 $remote_addr，禁止 $proxy_add_x_forwarded_for")
    void nginxOverwritesClientSuppliedXff() throws IOException {
        for (String relative : NGINX_ENTRY_FILES) {
            String active = activeConfigurationLines(repoText(relative));
            assertThat(active)
                    .as("%s 必须显式覆写 X-Forwarded-For（否则客户端自带的假值会到后端）", relative)
                    .contains("proxy_set_header X-Forwarded-For $remote_addr;");
            assertThat(active)
                    .as("%s 不得使用 $proxy_add_x_forwarded_for（追加会保留客户端伪造的最左值）", relative)
                    .doesNotContain("$proxy_add_x_forwarded_for");
        }
    }

    private static String repoText(String relative) throws IOException {
        return Files.readString(V2EndToEndFixture.repoFile(relative), StandardCharsets.UTF_8);
    }

    /** 去掉注释/空行，只留真正生效的配置行——注释里解释旧缺陷时允许出现 framework 等字样。 */
    private static String activeConfigurationLines(String text) {
        return text.lines()
                .map(String::trim)
                .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                .collect(Collectors.joining("\n"));
    }
}
