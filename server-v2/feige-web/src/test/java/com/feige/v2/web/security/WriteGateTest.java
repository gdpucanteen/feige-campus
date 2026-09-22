package com.feige.v2.web.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 停写闸门的取值语义（附录B Task 13 发布闸门）。
 *
 * <p>这里覆盖的不是"读文件"这个动作，而是<b>读不到时站在哪一边</b>：
 * 切换窗口里 {@code kubectl patch configmap} 的退出码为 0 并不代表写入口真的关了，
 * 唯一可信的是应用自己的判断。所以"文件缺失/内容不认识"必须落进"停写"而不是"放行"，
 * 而这条选择本身一旦被反向改动，下面的用例会红。
 */
class WriteGateTest {

    @TempDir
    Path dir;

    private Path gateFile(String content) throws IOException {
        Path file = dir.resolve("enabled");
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    @Test
    @DisplayName("闸门文件写 true 才放行，写 false 即停写")
    void fileValueDecides() throws Exception {
        assertThat(WriteGate.fileBacked(false, gateFile("true").toString()).frozen()).isFalse();
        assertThat(WriteGate.fileBacked(false, gateFile("false").toString()).frozen()).isTrue();
    }

    @Test
    @DisplayName("取值大小写与首尾空白不改变语义，其余任何内容一律停写")
    void onlyTheLiteralTrueOpensWrites() throws Exception {
        assertThat(WriteGate.fileBacked(false, gateFile("  TRUE  ").toString()).frozen()).isFalse();

        for (String garbage : List.of("", "yes", "1", "open", "True but with trailing junk", "false")) {
            assertThat(WriteGate.fileBacked(false, gateFile(garbage).toString()).frozen())
                    .as("内容 %s 不得被当成\"允许写入\"", garbage)
                    .isTrue();
        }
    }

    @Test
    @DisplayName("配了路径却读不到文件 = 停写（宁可误关不可误放）")
    void unreadableFileFailsClosed() throws Exception {
        Path missing = dir.resolve("not-created-yet");
        assertThat(WriteGate.fileBacked(false, missing.toString()).frozen())
                .as("ConfigMap 卷没挂上时放行写入，等于让 ETL 与在线写同时提交").isTrue();
    }

    @Test
    @DisplayName("留空路径表示本形态没有闸门文件，只看启动配置")
    void blankPathMeansStartupConfigOnly() {
        for (String blank : List.of("", "   ")) {
            assertThat(WriteGate.fileBacked(false, blank).frozen()).isFalse();
        }
        assertThat(WriteGate.fileBacked(false, null).frozen()).isFalse();
        assertThat(WriteGate.fileBacked(true, null).frozen()).isTrue();
    }

    @Test
    @DisplayName("启动配置是下限：闸门文件写 true 也压不回已停写的启动配置")
    void startupFloorCannotBeUndoneByTheFile() throws Exception {
        assertThat(WriteGate.fileBacked(true, gateFile("true").toString()).frozen())
                .as("V2_WRITE_FROZEN=true 时被 patch 成 true 就放开，等于让 ETL 未完成时开写")
                .isTrue();
    }

    @Test
    @DisplayName("闸门文件内容改动立即生效，不需要重建过滤器")
    void fileIsReReadOnEveryRequest() throws Exception {
        Path file = gateFile("true");
        V2GatewayGateFilter filter = new V2GatewayGateFilter(new ObjectMapper(), "2.0.0",
                WriteGate.fileBacked(false, file.toString()),
                new com.feige.v2.web.config.V2GatewayProperties(null, false, null, null, null).gateExemptPaths());

        assertThat(post(filter).getStatus()).isEqualTo(200);

        Files.writeString(file, "false", StandardCharsets.UTF_8);
        MockHttpServletResponse frozen = post(filter);
        assertThat(frozen.getStatus())
                .as("patch ConfigMap 之后必须不重启 Pod 就停写，否则切换窗口的停写是假的")
                .isEqualTo(503);

        Files.writeString(file, "true", StandardCharsets.UTF_8);
        assertThat(post(filter).getStatus()).isEqualTo(200);
    }

    /** 停写判据只加在写方法上：读请求在整个切换窗口里必须一直可用。 */
    private MockHttpServletResponse post(V2GatewayGateFilter filter) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v2/content/publish");
        request.addHeader(V2GatewayGateFilter.CLIENT_VERSION_HEADER, "2.0.0");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }
}
