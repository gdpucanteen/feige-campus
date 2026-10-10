package com.feige.v2.platform.lowcode;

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

    private ErrorCode codeOf(String schema, String expectedPageKey) {
        try {
            LowcodeSchemaPrecheck.requireV3Safe(schema, expectedPageKey);
        } catch (V2Exception ex) {
            return ex.errorCode();
        }
        return null;
    }

    @Test
    @DisplayName("slug 一致性：pageKey 与 slug 错位拒绝，一致通过，null 跳过")
    void slugConsistencyEnforced() {
        // 运行时按 slug 解析、客户端按 pageKey 拉取——错位即发布成功但运行时 404（2026-10-02 staging 实测）
        assertThat(codeOf(VALID_V3, "staging-home")).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(VALID_V3, "home")).doesNotThrowAnyException();
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(VALID_V3, null)).doesNotThrowAnyException();
        // 单参旧语义不受影响
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(VALID_V3)).doesNotThrowAnyException();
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
    @DisplayName("只有声明 schemaVersion 的页面才进入 v3 预检")
    void detectsV3DeclarationsWithoutTreatingLegacyAsV3() {
        assertThat(LowcodeSchemaPrecheck.declaresSchemaVersion(VALID_V3)).isTrue();
        assertThat(LowcodeSchemaPrecheck.declaresSchemaVersion("home-draft-schema-v1")).isFalse();
        assertThat(LowcodeSchemaPrecheck.declaresSchemaVersion("{\"pages\":{}}"))
                .isFalse();
        assertThat(LowcodeSchemaPrecheck.declaresSchemaVersion("{\"schemaVersion\":\"2.0\"}"))
                .isTrue();
        assertThat(LowcodeSchemaPrecheck.declaresSchemaVersion("{not-json"))
                .isFalse();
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

    // ---------- 3.1 容器节点 ----------

    private static String v3Page(String schemaVersion, String regionNodes) {
        return "{\"schemaVersion\":\"" + schemaVersion + "\",\"pageKey\":\"home\",\"target\":[\"h5\",\"mini-program\"]," +
                "\"pageMeta\":{\"title\":\"Home\",\"route\":{\"h5\":\"/home\",\"miniProgram\":\"/v2/pages/lowcode/index\"},\"templateKey\":\"campus-home-v1\"}," +
                "\"themeRef\":\"theme-campus-default-v1\",\"regions\":[{\"id\":\"r1\",\"layout\":{\"type\":\"stack\"},\"nodes\":[" + regionNodes + "]}]," +
                "\"actions\":[],\"dataBindings\":[],\"compatibility\":{\"minSupportedVersion\":\"1.0.0\",\"supportedTargets\":[\"h5\",\"mini-program\"],\"maxNodes\":300,\"maxSchemaBytes\":262144}," +
                "\"fallback\":{\"mode\":\"page-safe-fallback\",\"message\":\"Unable to load\"}," +
                "\"releaseMeta\":{\"createdBy\":\"test\",\"createdAt\":\"2026-09-30T00:00:00Z\"}}";
    }

    private static String textNode(String id, String content) {
        return "{\"id\":\"" + id + "\",\"componentType\":\"text\",\"componentVersion\":\"1.0.0\"," +
                "\"props\":{\"content\":\"" + content + "\"},\"style\":{},\"events\":[],\"visibleWhen\":null}";
    }

    private static String containerNode(String id, String children) {
        return "{\"id\":\"" + id + "\",\"componentType\":\"container\",\"componentVersion\":\"1.0.0\"," +
                "\"props\":{\"direction\":\"vertical\"},\"style\":{},\"events\":[],\"visibleWhen\":null" +
                (children.isEmpty() ? "" : ",\"nodes\":[" + children + "]") + "}";
    }

    @Test
    @DisplayName("3.1 容器：container 携带子节点通过预检")
    void container31Accepted() {
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(
                v3Page("3.1", containerNode("box", textNode("in1", "容器内文本"))))).doesNotThrowAnyException();
        // 纯 3.0 文档继续通过
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.0", textNode("n1", "hi")))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("V69：布局族（stack/row/grid/card）携带子节点通过预检；text 仍拒绝")
    void layoutFamilyCarriesChildren() {
        for (String layout : new String[]{"stack", "row", "grid", "card"}) {
            String layoutNode = containerNode("lay-" + layout, textNode("in-" + layout, "x"))
                    .replace("\"componentType\":\"container\"", "\"componentType\":\"" + layout + "\"");
            assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.1", layoutNode)))
                    .as("布局组件 %s 应可携带子节点", layout).doesNotThrowAnyException();
        }
    }

    @Test
    @DisplayName("3.1 children 红线：非容器携带 nodes 拒绝")
    void nodesOnNonContainerRejected() {
        String page = v3Page("3.1", textNode("n1", "hi") + "," + containerNode("box", textNode("in1", "x")));
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(page.replace(
                containerNode("box", textNode("in1", "x")),
                containerNode("box", textNode("in1", "x")).replace("\"componentType\":\"container\"",
                        "\"componentType\":\"text\"").replace("\"props\":{\"direction\":\"vertical\"}", "\"props\":{}"))))
                .hasMessageContaining("仅容器");
    }

    @Test
    @DisplayName("3.1 深度上限：容器嵌套 3 层 + 叶子（第 4 层）合法，再包一层拒绝")
    void containerDepthCapped() {
        // 合法：box1(d1) → box2(d2) → box3(d3) → leaf(d4)
        String nodes = textNode("leaf", "深层文本");
        for (int depth = 3; depth >= 1; depth--) {
            nodes = containerNode("box" + depth, nodes);
        }
        final String legalPage = v3Page("3.1", nodes);
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(legalPage)).doesNotThrowAnyException();

        // box4(d4) 再携带子节点（第 5 层）→ 拒绝
        final String deepPage = v3Page("3.1", containerNode("box-too-deep", nodes));
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(deepPage))
                .hasMessageContaining("容器嵌套最多");
    }

    // ---------- 3.2 自由坐标定位 ----------

    private static String absoluteContainer(String id, String children) {
        return "{\"id\":\"" + id + "\",\"componentType\":\"container\",\"componentVersion\":\"1.0.0\"," +
                "\"props\":{\"direction\":\"absolute\"},\"style\":{},\"events\":[],\"visibleWhen\":null" +
                (children.isEmpty() ? "" : ",\"nodes\":[" + children + "]") + "}";
    }

    private static String positionedNode(String id) {
        return "{\"id\":\"" + id + "\",\"componentType\":\"text\",\"componentVersion\":\"1.0.0\"," +
                "\"props\":{\"content\":\"漂浮\"},\"style\":{\"left\":\"120px\",\"top\":88},\"events\":[],\"visibleWhen\":null}";
    }

    @Test
    @DisplayName("3.2 自由坐标：absolute 容器 + 子节点 style.left/top 通过预检")
    void absolute32Accepted() {
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(
                v3Page("3.2", absoluteContainer("canvas", positionedNode("free1"))))).doesNotThrowAnyException();
        // 无 left/top 的 3.2 声明同样合法（版本声明先行）
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(
                v3Page("3.2", absoluteContainer("canvas", textNode("in1", "hi"))))).doesNotThrowAnyException();
        // 纯 3.0/3.1 文档不受影响
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.1", containerNode("box", "")))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("3.2 红线：left/top 是 style 白名单字段，未知样式键与非法版本仍拒绝")
    void absolute32RedLines() {
        // style.left 合法；unknown style 键仍拒绝
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(
                v3Page("3.2", positionedNode("n1")))).doesNotThrowAnyException();
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.2",
                positionedNode("n1").replace("\"top\":88", "\"top\":88,\"right\":9"))))
                .hasMessageContaining("style");
        // 4.0 未登记版本拒绝
        assertThat(codeOf(v3Page("4.0", positionedNode("n1")))).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }
}
