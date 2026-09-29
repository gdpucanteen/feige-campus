package com.feige.v2.web.rest.lowcode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

/**
 * 低代码 v3 发布前红线预检测试（工程手册 §7.2）。
 * 口径：带 schemaVersion 的内容才按 v3 校验；红线不通过 → VALIDATION_FAILED。
 */
@DisplayName("LowcodeSchemaPrecheck：v3 红线预检")
class LowcodeSchemaPrecheckTest {

    private static final String VALID_V3 = "{\"schemaVersion\":\"3.0\",\"pageKey\":\"home\",\"regions\":"
            + "[{\"id\":\"r1\",\"nodes\":[{\"id\":\"n1\",\"componentType\":\"text\",\"componentVersion\":\"1.0.0\","
            + "\"props\":{\"content\":\"hi\"}}]}],\"actions\":[{\"id\":\"go\",\"actionType\":\"navigate\","
            + "\"config\":{\"target\":\"internal-page\",\"pageKey\":\"activity-detail\"}}]}";

    private ErrorCode codeOf(String schema) {
        try {
            LowcodeSchemaPrecheck.requireV3Safe(schema);
        } catch (V2Exception ex) {
            return ex.errorCode();
        }
        return null;
    }

    @Test
    @DisplayName("合法 v3 通过；存量 v2（无 schemaVersion）直接放行")
    void validAndLegacyPass() {
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(VALID_V3)).doesNotThrowAnyException();
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(
                "{\"pages\":{\"home\":{\"blocks\":[]}}}")).doesNotThrowAnyException();
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(null)).doesNotThrowAnyException();
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe("   ")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("非法 JSON / 错误版本 / pageKey 形态非法")
    void structureRedLines() {
        assertThat(codeOf("not-json{")).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf("{\"schemaVersion\":\"2.0\",\"pageKey\":\"home\"}")).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf("{\"schemaVersion\":\"3.0\",\"pageKey\":\"Bad_Key!\",\"regions\":[]}"))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("危险协议/脚本注入被拒（props 等开放字段也深扫）")
    void dangerousContentRejected() {
        assertThat(codeOf("{\"schemaVersion\":\"3.0\",\"pageKey\":\"home\",\"regions\":[],"
                + "\"actions\":[{\"id\":\"e1\",\"actionType\":\"navigate\","
                + "\"config\":{\"target\":\"external-link\",\"externalUrl\":\"javascript:alert(1)\"}}]}"))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf("{\"schemaVersion\":\"3.0\",\"pageKey\":\"home\",\"regions\":[{\"id\":\"r1\","
                + "\"nodes\":[{\"id\":\"n1\",\"componentType\":\"text\",\"componentVersion\":\"1.0.0\","
                + "\"props\":{\"content\":\"<script>alert(1)</script>\"}}]}]}"))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("动作白名单外 / 外链非 https / 租户参数 / 数据源形态 全部被拒")
    void actionRedLines() {
        assertThat(codeOf("{\"schemaVersion\":\"3.0\",\"pageKey\":\"home\",\"regions\":[],"
                + "\"actions\":[{\"id\":\"a1\",\"actionType\":\"invoke-api\",\"config\":{}}]}"))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf("{\"schemaVersion\":\"3.0\",\"pageKey\":\"home\",\"regions\":[],"
                + "\"actions\":[{\"id\":\"a2\",\"actionType\":\"navigate\","
                + "\"config\":{\"target\":\"external-link\",\"externalUrl\":\"http://feige.com/x\"}}]}"))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf("{\"schemaVersion\":\"3.0\",\"pageKey\":\"home\",\"regions\":[],"
                + "\"actions\":[{\"id\":\"a3\",\"actionType\":\"navigate\",\"config\":{\"target\":\"internal-page\","
                + "\"pageKey\":\"activity-detail\",\"params\":{\"schoolId\":{\"type\":\"literal\",\"value\":\"42\"}}}}]}"))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf("{\"schemaVersion\":\"3.0\",\"pageKey\":\"home\",\"regions\":[],"
                + "\"dataBindings\":[{\"sourceId\":\"https://evil.example.com\",\"targetNodeId\":\"n1\",\"fieldMapping\":[]}]}"))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("体积超 256KB / 节点超 1000 被拒")
    void limitRedLines() {
        StringBuilder filler = new StringBuilder("{\"schemaVersion\":\"3.0\",\"pageKey\":\"home\",\"regions\":[],\"pad\":\"");
        filler.append("a".repeat(262200));
        filler.append("\"}");
        assertThat(codeOf(filler.toString())).isEqualTo(ErrorCode.VALIDATION_FAILED);

        StringBuilder nodes = new StringBuilder("{\"schemaVersion\":\"3.0\",\"pageKey\":\"home\",\"regions\":[{\"id\":\"r1\",\"nodes\":[");
        for (int i = 0; i < 1001; i++) {
            if (i > 0) {
                nodes.append(',');
            }
            nodes.append("{\"id\":\"n").append(i).append("\",\"componentType\":\"text\",\"componentVersion\":\"1.0.0\"}");
        }
        nodes.append("]}]}");
        assertThat(codeOf(nodes.toString())).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }
}
