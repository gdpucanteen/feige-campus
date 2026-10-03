package com.feige.v2.web.rest.lowcode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

@DisplayName("LowcodeSchemaPrecheck：v3 发布预检")
class LowcodeSchemaPrecheckTest {

    private static final String VALID_V3 = "{" +
            "\"schemaVersion\":\"3.0\",\"pageKey\":\"home\",\"target\":[\"h5\",\"mini-program\"]," +
            "\"pageMeta\":{\"title\":\"Home\",\"route\":{\"h5\":\"/home\",\"miniProgram\":\"/v2/pages/lowcode/index\"},\"templateKey\":\"campus-home-v1\"}," +
            "\"themeRef\":\"theme-campus-default-v1\",\"regions\":[{" +
            "\"id\":\"r1\",\"layout\":{\"type\":\"stack\"},\"nodes\":[{" +
            "\"id\":\"n1\",\"componentType\":\"text\",\"componentVersion\":\"1.0.0\"," +
            "\"props\":{\"content\":\"hi\"},\"style\":{},\"events\":[],\"visibleWhen\":null}]}]," +
            "\"actions\":[{\"id\":\"go\",\"actionType\":\"navigate\",\"config\":{\"target\":\"internal-page\",\"pageKey\":\"activity-detail\"}}]," +
            "\"dataBindings\":[],\"compatibility\":{\"minSupportedVersion\":\"1.0.0\",\"supportedTargets\":[\"h5\",\"mini-program\"],\"maxNodes\":300,\"maxSchemaBytes\":262144}," +
            "\"fallback\":{\"mode\":\"page-safe-fallback\",\"message\":\"Unable to load\"}," +
            "\"releaseMeta\":{\"createdBy\":\"test\",\"createdAt\":\"2026-09-30T00:00:00Z\"}}";

    private ErrorCode codeOf(String schema) {
        try {
            LowcodeSchemaPrecheck.requireV3Safe(schema);
        } catch (V2Exception ex) {
            return ex.errorCode();
        }
        return null;
    }

    @Test
    @DisplayName("完整 v3 Schema 通过，空值、legacy 和非对象 fail-closed")
    void validOnlyAndLegacyRejected() {
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(VALID_V3)).doesNotThrowAnyException();
        assertThat(codeOf(null)).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf("   ")).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf("{\"pages\":{\"home\":{\"blocks\":[]}}}")).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf("[]")).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf("null")).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("根结构、页面元数据和兼容性字段必须完整")
    void requiredStructureRejected() {
        assertThat(codeOf("{\"schemaVersion\":\"3.0\",\"pageKey\":\"home\"}"))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf(VALID_V3.replace("\"pageMeta\":{", "\"unknown\":1,\"pageMeta\":{")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf(VALID_V3.replace("\"compatibility\":{", "\"compatibility\":{\"unknown\":1,")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf(VALID_V3.replace("\"pageKey\":\"home\"", "\"pageKey\":\"Bad_Key!\"")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("组件、路由、数据源和字段映射必须来自注册白名单")
    void registryReferencesRejected() {
        assertThat(codeOf(VALID_V3.replace("\"componentType\":\"text\"", "\"componentType\":\"unknown-widget\"")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf(VALID_V3.replace("\"pageKey\":\"activity-detail\"", "\"pageKey\":\"not-registered\"")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        String withBinding = VALID_V3.replace("\"dataBindings\":[]",
                "\"dataBindings\":[{\"sourceId\":\"ds-not-registered\",\"targetNodeId\":\"n1\",\"fieldMapping\":[{\"from\":\"evil\",\"to\":\"props.items\"}]}]");
        assertThat(codeOf(withBinding)).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("动作安全边界和登录链路必须通过服务端复核")
    void actionRedLines() {
        assertThat(codeOf(VALID_V3.replace("\"target\":\"internal-page\",\"pageKey\":\"activity-detail\"",
                "\"target\":\"external-link\",\"externalUrl\":\"https://evil.example.com\"")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf(VALID_V3.replace("\"target\":\"internal-page\",\"pageKey\":\"activity-detail\"",
                "\"target\":\"internal-page\",\"pageKey\":\"activity-detail\",\"params\":{\"schoolId\":{\"type\":\"literal\",\"value\":\"42\"}}")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf(VALID_V3.replace("\"actions\":[{\"id\":\"go\",\"actionType\":\"navigate\",\"config\":{\"target\":\"internal-page\",\"pageKey\":\"activity-detail\"}}]",
                "\"actions\":[{\"id\":\"gate\",\"actionType\":\"login-gate\",\"config\":{\"continueActionId\":\"gate\"}}]")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("UTF-8 大小和节点数量限制生效")
    void limitsRejected() {
        StringBuilder filler = new StringBuilder(VALID_V3.replace("\"releaseMeta\":{", "\"pad\":\""));
        filler.append("a".repeat(262200));
        filler.append("\",\"releaseMeta\":{}");
        assertThat(codeOf(filler.toString())).isEqualTo(ErrorCode.VALIDATION_FAILED);

        StringBuilder nodes = new StringBuilder(VALID_V3.replace("{\"id\":\"n1\",\"componentType\":\"text\",\"componentVersion\":\"1.0.0\",\"props\":{\"content\":\"hi\"},\"style\":{},\"events\":[],\"visibleWhen\":null}", "__NODES__"));
        StringBuilder list = new StringBuilder();
        for (int i = 0; i < 1001; i++) {
            if (i > 0) list.append(',');
            list.append("{\"id\":\"n").append(i).append("\",\"componentType\":\"text\",\"componentVersion\":\"1.0.0\",\"props\":{\"content\":\"x\"},\"style\":{},\"events\":[],\"visibleWhen\":null}");
        }
        assertThat(codeOf(nodes.toString().replace("__NODES__", list.toString()))).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }
}
