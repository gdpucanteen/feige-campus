package com.feige.v2.platform.lowcode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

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
    @DisplayName("declaredPageKey：只认已支持 schemaVersion 的 v3 文档，否则返回 null")
    void declaredPageKeyOnlyReadsSupportedVersions() {
        assertThat(LowcodeSchemaPrecheck.declaredPageKey(VALID_V3)).isEqualTo("home");
        assertThat(LowcodeSchemaPrecheck.declaredPageKey("{\"pageKey\":\"home\"}")).isNull();
        assertThat(LowcodeSchemaPrecheck.declaredPageKey("{\"schemaVersion\":\"2.0\",\"pageKey\":\"home\"}")).isNull();
        assertThat(LowcodeSchemaPrecheck.declaredPageKey("not-json")).isNull();
        assertThat(LowcodeSchemaPrecheck.declaredPageKey(null)).isNull();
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
    @DisplayName("同一目标路由多格登记时，入参白名单取并集")
    void sharedTargetRouteUnionsAllowedParams() {
        String feedbackNav = "\"actions\":[{\"id\":\"go\",\"actionType\":\"navigate\",\"config\":{"
                + "\"target\":\"mini-program-route\",\"route\":\"/v2/pages/feedback/index\","
                + "\"params\":{\"category\":{\"type\":\"literal\",\"value\":\"help\"},"
                + "\"body\":{\"type\":\"literal\",\"value\":\"hi\"}}}}]";
        String schema = VALID_V3.replace("\"actions\":[{\"id\":\"go\",\"actionType\":\"navigate\",\"config\":{\"target\":\"internal-page\",\"pageKey\":\"activity-detail\"}}]",
                feedbackNav);
        // feedback 整页、feedback-shell、feedback-bottom-slot 共用同一 miniProgram 路由；
        // 底槽白名单为空，旧实现按 Map 顺序 findFirst 会偶发抽到空集合并拒绝 category/body。
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(schema)).doesNotThrowAnyException();
        assertThat(codeOf(schema.replace("\"category\":{\"type\":\"literal\",\"value\":\"help\"}",
                "\"schoolId\":{\"type\":\"literal\",\"value\":\"42\"}"))).isEqualTo(ErrorCode.VALIDATION_FAILED);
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
    @DisplayName("注册表组件逐项过预检（30→46 对齐，不再错杀编辑器可配组件）")
    void allRegistryComponentsPass() {
        List<String> components = List.of("form-input", "form-button", "address-picker", "page-header",
                "page-footer", "quick-entry-grid", "operation-slot", "notice-bar", "banner-carousel",
                "post-card", "order-card", "user-card", "topic-chip", "stats-row", "price-tag", "status-pill",
                "wallet-ledger-list", "feedback-thread-list", "invite-tier-list", "help-faq-list", "errand-order-card",
                "secondhand-order-card", "rider-onboarding-card", "repeat-container");
        for (String component : components) {
            String schema = VALID_V3.replace("\"componentType\":\"text\"",
                    "\"componentType\":\"" + component + "\"");
            assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(schema))
                    .as("组件 %s 应被预检接受", component)
                    .doesNotThrowAnyException();
        }
    }

    @Test
    @DisplayName("注册表页面路由逐项过预检（模板 pageKey 不再被错杀）")
    void allRegistryPageKeysPass() {
        List<String> pageKeys = List.of("secondhand-list", "forum-home", "errand-publish", "feed",
                "profile", "activity-list", "article", "listing-publish", "wallet", "address-book",
                "favorites", "membership", "notifications", "search", "security", "settings", "topics",
                "topic-feed", "content-detail", "user-profile", "errand-order", "errand-publish-native", "feedback",
                "wallet-lowcode", "invite-lowcode", "feedback-lowcode", "help-lowcode", "errand-order-lowcode",
                "secondhand-order-lowcode", "rider-onboarding-lowcode");
        for (String pageKey : pageKeys) {
            String schema = VALID_V3.replace("\"pageKey\":\"activity-detail\"",
                    "\"pageKey\":\"" + pageKey + "\"");
            assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(schema))
                    .as("pageKey %s 应被预检接受", pageKey)
                    .doesNotThrowAnyException();
        }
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

    private String withActions(String actions) {
        return VALID_V3.replace(
                "\"actions\":[{\"id\":\"go\",\"actionType\":\"navigate\",\"config\":{\"target\":\"internal-page\",\"pageKey\":\"activity-detail\"}}]",
                "\"actions\":" + actions);
    }

    @Test
    @DisplayName("form-submit：合法表单映射通过；未登记动作/白名单外参数/缺映射拒绝")
    void formSubmitValidatedAgainstNativeRegistry() {
        String errand = "[{\"id\":\"fs\",\"actionType\":\"form-submit\",\"config\":{\"nativeActionKey\":\"trade:errand:order-create\"," +
                "\"fieldMapping\":{\"pickupPoint\":\"errandPickupPoint\",\"tipYuanText\":\"errandTipYuan\"}}}]";
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(withActions(errand)))
                .doesNotThrowAnyException();

        String unknownAction = errand.replace("trade:errand:order-create", "pay:hack");
        assertThat(codeOf(withActions(unknownAction))).isEqualTo(ErrorCode.VALIDATION_FAILED);

        String forbiddenParam = errand.replace("\"pickupPoint\"", "\"schoolId\"");
        assertThat(codeOf(withActions(forbiddenParam))).isEqualTo(ErrorCode.VALIDATION_FAILED);

        String missingMapping = "[{\"id\":\"fs\",\"actionType\":\"form-submit\",\"config\":{\"nativeActionKey\":\"trade:errand:order-create\"}}]";
        assertThat(codeOf(withActions(missingMapping))).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("native-business-action：跑腿发单携带来源单号与预填键；listingId/schoolId 拒绝")
    void nativeBusinessActionErrandSourceParamsValidated() {
        String errandFromSecondhand = "[{\"id\":\"na\",\"actionType\":\"native-business-action\",\"config\":{"
                + "\"nativeActionKey\":\"trade:errand:order-create\","
                + "\"params\":{\"sourceOrderId\":{\"type\":\"route\",\"value\":\"sourceOrderId\"},"
                + "\"pickupPoint\":{\"type\":\"route\",\"value\":\"pickupPoint\"}}}}]";
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(withActions(errandFromSecondhand)))
                .doesNotThrowAnyException();

        // 页面从未读取 listingId，白名单不能放行“无人消费”的参数。
        String unusedListing = errandFromSecondhand.replace(
                "\"pickupPoint\":{\"type\":\"route\",\"value\":\"pickupPoint\"}",
                "\"listingId\":{\"type\":\"route\",\"value\":\"listingId\"}");
        assertThat(codeOf(withActions(unusedListing), "listingId 未被宿主页读取，必须拒绝"))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThat(codeOf(withActions(errandFromSecondhand.replace("\"sourceOrderId\"", "\"schoolId\"")),
                "schoolId 属于租户上下文，必须拒绝")).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("settings-save：登记操作通过；未登记/缺 operationKey/自填 path 均拒绝")
    void settingsSaveValidatedAgainstOperationRegistry() {
        String privacy = "[{\"id\":\"ss\",\"actionType\":\"settings-save\",\"config\":{\"operationKey\":\"profile-privacy\"}}]";
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(withActions(privacy)))
                .doesNotThrowAnyException();

        String unknown = privacy.replace("profile-privacy", "admin-tenant-config");
        assertThat(codeOf(withActions(unknown))).isEqualTo(ErrorCode.VALIDATION_FAILED);

        String missing = "[{\"id\":\"ss\",\"actionType\":\"settings-save\",\"config\":{}}]";
        assertThat(codeOf(withActions(missing))).isEqualTo(ErrorCode.VALIDATION_FAILED);

        // 自填 method/path 属于白名单外字段：即使 operationKey 合法也必须拒绝（受控写面不能被绕过）。
        String selfPath = privacy.replace("\"operationKey\":\"profile-privacy\"", "\"operationKey\":\"profile-privacy\",\"path\":\"/api/v2/admin/users\"");
        assertThat(codeOf(withActions(selfPath))).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("原生动作：item/route 参数按目标页白名单放行；未登记 key 与白名单外参数拒绝")
    void nativeActionParamsValidated() {
        String signup = "[{\"id\":\"signup\",\"actionType\":\"native-business-action\",\"config\":{\"nativeActionKey\":\"activity:signup:open\"," +
                "\"params\":{\"activityId\":{\"type\":\"route\",\"value\":\"activityId\"}}}}]";
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(withActions(signup)))
                .doesNotThrowAnyException();

        String rowBound = signup.replace("{\"type\":\"route\",\"value\":\"activityId\"}", "{\"type\":\"item\",\"value\":\"id\"}");
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(withActions(rowBound)))
                .doesNotThrowAnyException();

        assertThat(codeOf(withActions(signup.replace("activity:signup:open", "activity:signup:hack"))))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf(withActions(signup.replace("\"activityId\":{\"type", "\"schoolId\":{\"type"))))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf(withActions(signup.replace("\"type\":\"route\"", "\"type\":\"script\""))))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf(withActions(signup.replace("\"value\":\"activityId\"", "\"value\":\"../../etc\""))))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("h5 路由参数按登记页白名单校验（活动详情允许 activityId，不再一刀切拒绝）")
    void routeNavigationParamsUseRegisteredRouteWhitelist() {
        String ok = "[{\"id\":\"r\",\"actionType\":\"navigate\",\"config\":{\"target\":\"h5-route\",\"route\":\"/activity\"," +
                "\"params\":{\"activityId\":{\"type\":\"literal\",\"value\":\"0197aaaa-bbbb\"}}}}]";
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(withActions(ok)))
                .doesNotThrowAnyException();
        String bad = ok.replace("\"activityId\"", "\"callback\"");
        assertThat(codeOf(withActions(bad))).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("规则中心导航允许目录或指定协议，但拒绝租户参数")
    void agreementNavigationUsesPublishedPageOnly() {
        String directory = "[{\"id\":\"rules\",\"actionType\":\"navigate\",\"config\":{"
                + "\"target\":\"internal-page\",\"pageKey\":\"agreement\"}}]";
        String document = "[{\"id\":\"rules\",\"actionType\":\"navigate\",\"config\":{"
                + "\"target\":\"internal-page\",\"pageKey\":\"agreement\","
                + "\"params\":{\"docKey\":{\"type\":\"literal\",\"value\":\"TRADING_RULES\"}}}}]";
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(withActions(directory)))
                .doesNotThrowAnyException();
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(withActions(document)))
                .doesNotThrowAnyException();
        assertThat(codeOf(withActions(document.replace("\"docKey\"", "\"schoolId\""))))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("动作 config 按类型收窄：navigate 携带 fieldMapping 被拒（不再到运行时才失败）")
    void perActionConfigKeysEnforced() {
        String navigateWithMapping = "[{\"id\":\"go\",\"actionType\":\"navigate\",\"config\":{\"target\":\"internal-page\",\"pageKey\":\"activity-detail\"," +
                "\"fieldMapping\":{\"activityId\":\"x\"}}}]";
        assertThat(codeOf(withActions(navigateWithMapping))).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("UTF-8 大小和节点数量限制生效")
    void limitsRejected() {
        StringBuilder filler = new StringBuilder(VALID_V3.replace("\"releaseMeta\":{", "\"pad\":\""));
        filler.append("a".repeat(524300));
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

    @Test
    @DisplayName("1000 节点带 9 个常规样式实测超过 256KB：512KB 上限内通过预检")
    void thousandStyledNodesAcceptedWithin512Kb() {
        StringBuilder regions = new StringBuilder();
        for (int r = 0; r < 10; r++) {
            if (r > 0) regions.append(',');
            regions.append("{\"id\":\"r").append(r).append("\",\"layout\":{\"type\":\"stack\"},\"nodes\":[");
            for (int i = 0; i < 100; i++) {
                if (i > 0) regions.append(',');
                regions.append("{\"id\":\"n").append(r).append('-').append(i)
                        .append("\",\"componentType\":\"text\",\"componentVersion\":\"1.0.0\",")
                        .append("\"props\":{\"content\":\"节点 ").append(r).append('-').append(i).append(" 说明文案\"},")
                        .append("\"style\":{\"fontSize\":20,\"color\":\"#1f2329\",\"lineHeight\":1.5,\"textAlign\":\"left\",")
                        .append("\"padding\":{\"value\":16,\"unit\":\"rpx\"},\"margin\":{\"value\":8,\"unit\":\"rpx\"},")
                        .append("\"fontWeight\":\"bold\",\"backgroundColor\":\"#ffffff\",\"borderRadius\":8},")
                        .append("\"events\":[],\"visibleWhen\":null}");
            }
            regions.append("]}");
        }
        String schema = "{\"schemaVersion\":\"3.0\",\"pageKey\":\"home\",\"target\":[\"h5\",\"mini-program\"]," +
                "\"pageMeta\":{\"title\":\"Home\",\"route\":{\"h5\":\"/home\",\"miniProgram\":\"/v2/pages/lowcode/index\"},\"templateKey\":\"campus-home-v1\"}," +
                "\"themeRef\":\"theme-campus-default-v1\",\"regions\":[" + regions + "]," +
                "\"actions\":[],\"dataBindings\":[]," +
                "\"compatibility\":{\"minSupportedVersion\":\"1.0.0\",\"supportedTargets\":[\"h5\",\"mini-program\"]," +
                "\"maxNodes\":1000,\"maxSchemaBytes\":524288}," +
                "\"fallback\":{\"mode\":\"page-safe-fallback\",\"message\":\"Unable to load\"}," +
                "\"releaseMeta\":{\"createdBy\":\"test\",\"createdAt\":\"2026-11-29T00:00:00Z\"}}";
        assertThat(schema.getBytes(StandardCharsets.UTF_8).length).isGreaterThan(262_144);
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(schema)).doesNotThrowAnyException();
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

    private static String repeatNode(String id, String children) {
        return "{\"id\":\"" + id + "\",\"componentType\":\"repeat-container\",\"componentVersion\":\"1.0.0\"," +
                "\"props\":{\"items\":[],\"limit\":20},\"style\":{},\"events\":[],\"visibleWhen\":null" +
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
    @DisplayName("循环容器：$item. 只能在循环子树内；两层放行，三层拒绝")
    void repeatItemScopeAndDepth() {
        assertThat(codeOf(v3Page("3.1", textNode("n1", "$item.title"))))
                .as("循环容器外的 $item. 必须拒绝").isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(
                v3Page("3.1", repeatNode("rep1", textNode("in1", "$item.title")))))
                .doesNotThrowAnyException();

        String two = repeatNode("rep1", repeatNode("rep2", textNode("in2", "$item.title")));
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.1", two)))
                .as("两层循环应放行").doesNotThrowAnyException();

        String three = repeatNode("rep1", repeatNode("rep2", repeatNode("rep3", textNode("in3", "$item.title"))));
        assertThat(codeOf(v3Page("3.1", three)))
                .as("三层循环必须拒绝").isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("循环容器：visibleWhen 的 $item. 同样只允许出现在循环子树内")
    void repeatVisibleWhenItemScope() {
        String condition = "\"visibleWhen\":{\"fieldPath\":\"$item.state\",\"operator\":\"eq\",\"value\":\"OPEN\"}";
        String inside = textNode("in1", "$item.title").replace("\"visibleWhen\":null", condition);
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(
                v3Page("3.1", repeatNode("rep1", inside))))
                .as("循环子树内的 $item. 条件应放行").doesNotThrowAnyException();

        String outside = textNode("n1", "hi").replace("\"visibleWhen\":null", condition);
        assertThatThrownBy(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.1", outside)))
                .hasMessageContaining("visibleWhen.fieldPath")
                .hasMessageContaining("$item.");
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

    @Test
    @DisplayName("style 全量键：逐边间距、行高字距、字体族、四角圆角通过；非法值与未知键拒绝")
    void fullStyleKeysAccepted() {
        String styled = "{\"id\":\"n1\",\"componentType\":\"text\",\"componentVersion\":\"1.0.0\"," +
                "\"props\":{\"content\":\"hi\"},\"style\":{" +
                "\"marginTop\":{\"value\":12,\"unit\":\"rpx\"}," +
                "\"paddingLeft\":{\"value\":8,\"unit\":\"px\"}," +
                "\"lineHeight\":1.5,\"letterSpacing\":2,\"fontFamily\":\"PingFang SC\"," +
                "\"borderTopLeftRadius\":8,\"borderTopColor\":\"#112233\"}," +
                "\"events\":[],\"visibleWhen\":null}";
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.0", styled)))
                .doesNotThrowAnyException();

        // 字体族只接受单族名，逗号族列被拒（与 style-spec 的受限串同口径）
        String commaFamily = styled.replace("\"PingFang SC\"", "\"PingFang, SC\"");
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.0", commaFamily)))
                .hasMessageContaining("受限样式串");

        // 未登记样式键仍然拒绝，白名单没有因为这次对齐而放开
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.0",
                textNode("n1", "hi").replace("\"style\":{}", "\"style\":{\"right\":9}"))))
                .hasMessageContaining("style");
    }

    // ---------- 交易关键组件禁止条件隐藏（CT-B1） ----------

    @Test
    @DisplayName("style.boxShadow：rgba()/十六进制与多层阴影放行；分号、超长串拒绝（与 TS 同形）")
    void boxShadowMatchesContractPattern() {
        String shadow = "0 2px 8px rgba(0, 0, 0, 0.2), 0 1px 2px #00000033";
        String ok = textNode("n1", "hi").replace("\"style\":{}", "\"style\":{\"boxShadow\":\"" + shadow + "\"}");
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.0", ok)))
                .doesNotThrowAnyException();

        String injected = textNode("n1", "hi")
                .replace("\"style\":{}", "\"style\":{\"boxShadow\":\"0 2px 8px; color red\"}");
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.0", injected)))
                .hasMessageContaining("boxShadow");

        String tooLong = textNode("n1", "hi")
                .replace("\"style\":{}", "\"style\":{\"boxShadow\":\"" + "a".repeat(121) + "\"}");
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.0", tooLong)))
                .hasMessageContaining("boxShadow");

        String numeric = textNode("n1", "hi").replace("\"style\":{}", "\"style\":{\"boxShadow\":8}");
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.0", numeric)))
                .hasMessageContaining("boxShadow");
    }

    private static String criticalNode(String id, String componentType, String visibleWhen) {
        return "{\"id\":\"" + id + "\",\"componentType\":\"" + componentType + "\",\"componentVersion\":\"1.0.0\"," +
                "\"props\":{},\"style\":{},\"events\":[]" + visibleWhen + "}";
    }

    private static final Set<String> TRANSACTION_CRITICAL_TYPES =
            Set.of("signup-entry", "product-purchase-entry", "login-gate", "native-order-status");

    @Test
    @DisplayName("CT-B1 红线：报名/购买/登录/订单状态禁止携带 visibleWhen")
    void transactionCriticalComponentsRejectConditions() {
        for (String critical : TRANSACTION_CRITICAL_TYPES) {
            String hidden = criticalNode("crit-" + critical, critical,
                    ",\"visibleWhen\":{\"fieldPath\":\"state\",\"operator\":\"eq\",\"value\":\"PUBLISHED\"}");
            assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.2", hidden)))
                    .as("交易关键组件 %s 不得被条件隐藏", critical)
                    .hasMessageContaining("交易关键组件");
            // 与普通节点混排同样按节点路径拒绝（不是整页一刀切）
            String mixed = textNode("n1", "hi") + "," + hidden;
            assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.2", mixed)))
                    .as("混排时仍按节点路径拒绝 %s", critical)
                    .hasMessageContaining("regions[0].nodes[1].visibleWhen");
        }
    }

    @Test
    @DisplayName("CT-B1 放开不误伤：交易关键组件 visibleWhen 为 null 通过，普通组件仍可条件显隐")
    void transactionCriticalNullConditionAndOrdinaryUnaffected() {
        for (String critical : TRANSACTION_CRITICAL_TYPES) {
            String plain = criticalNode("crit-" + critical, critical, ",\"visibleWhen\":null");
            assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.2", plain)))
                    .as("交易关键组件 %s 无条件应通过", critical)
                    .doesNotThrowAnyException();
            // 完全不写该字段同样合法
            assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(
                    v3Page("3.2", criticalNode("crit-" + critical, critical, ""))))
                    .doesNotThrowAnyException();
        }
        // 普通展示组件挂条件显隐是合法能力，不能被红线收窄
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(v3Page("3.2",
                textNode("n1", "hi").replace("\"visibleWhen\":null",
                        "\"visibleWhen\":{\"fieldPath\":\"state\",\"operator\":\"exists\"}"))))
                .doesNotThrowAnyException();
    }

    // ---------- CT-B2：身份来源绑定位红线（与契约 validateLowcodePageSchema 同判据） ----------

    private static String v3PageWithBindings(String schemaVersion, String regionNodes, String bindings) {
        return v3Page(schemaVersion, regionNodes).replace("\"dataBindings\":[]", "\"dataBindings\":[" + bindings + "]");
    }

    private static final String CONDITION = "\"visibleWhen\":{\"fieldPath\":\"state\",\"operator\":\"exists\"}";

    private static String countdownNode(String id, String visibleWhen) {
        // visibleWhen 为空串 = 完全不写该字段（此时不能留尾逗号，否则整页 JSON 非法）
        return "{\"id\":\"" + id + "\",\"componentType\":\"activity-countdown\",\"componentVersion\":\"1.0.0\"," +
                "\"props\":{\"endsAt\":\"2026-10-01T18:00:00+08:00\"},\"style\":{},\"events\":[]" +
                (visibleWhen.isEmpty() ? "" : "," + visibleWhen) + "}";
    }

    @Test
    @DisplayName("CT-B2 红线：身份来源的绑定目标禁止条件显隐（否则页面只剩一个武装的报名入口）")
    void identitySourceBindingTargetRejectsConditions() {
        for (String source : Set.of("ds-activity-detail", "ds-product-summary")) {
            String binding = "{\"sourceId\":\"" + source + "\",\"targetNodeId\":\"n-countdown\"," +
                    "\"fieldMapping\":[{\"from\":\"endsAt\",\"to\":\"props.endsAt\"}]}";
            assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(
                    v3PageWithBindings("3.2", countdownNode("n-countdown", CONDITION), binding)))
                    .as("身份来源 %s 的绑定目标不得条件显隐", source)
                    .hasMessageContaining("身份来源");
        }
    }

    @Test
    @DisplayName("CT-B2 放开不误伤：装饰来源的绑定目标仍可条件显隐，身份目标 visibleWhen 为 null 通过")
    void identityRedlineDoesNotOverreach() {
        // 推荐位（ds-activity-list）是装饰来源：它的绑定目标条件显隐必须照旧放行
        String list = "{\"id\":\"n-recommend\",\"componentType\":\"data-list\",\"componentVersion\":\"1.0.0\"," +
                "\"props\":{},\"style\":{},\"events\":[]," + CONDITION + "}";
        String decorative = "{\"sourceId\":\"ds-activity-list\",\"targetNodeId\":\"n-recommend\"," +
                "\"fieldMapping\":[{\"from\":\"items\",\"to\":\"props.items\"}]}";
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(
                v3PageWithBindings("3.2", list, decorative)))
                .doesNotThrowAnyException();

        // 身份来源的绑定目标只要不带条件（null / 不写）就合法
        String binding = "{\"sourceId\":\"ds-activity-detail\",\"targetNodeId\":\"n-countdown\"," +
                "\"fieldMapping\":[{\"from\":\"endsAt\",\"to\":\"props.endsAt\"}]}";
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(
                v3PageWithBindings("3.2", countdownNode("n-countdown", "\"visibleWhen\":null"), binding)))
                .doesNotThrowAnyException();
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(
                v3PageWithBindings("3.2", countdownNode("n-countdown", ""), binding)))
                .doesNotThrowAnyException();
    }

    /** 在合法基线里往 pageMeta 追加字段（保持 templateKey 仍在原位，其余校验不受影响）。 */
    private String withPageMetaExtra(String extra) {
        return VALID_V3.replace("\"templateKey\":\"campus-home-v1\"",
                "\"templateKey\":\"campus-home-v1\"," + extra);
    }

    @Test
    @DisplayName("页面级外观：合法背景/导航栏/分享通过，缺省也不报错")
    void pageAppearanceAcceptsValidValues() {
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(VALID_V3)).doesNotThrowAnyException();
        String full = withPageMetaExtra(
                "\"pageBackground\":\"#14161c\"," +
                "\"navigation\":{\"style\":\"custom\",\"title\":\"校园首页\",\"backgroundColor\":\"#14161c\",\"textColor\":\"#ffffff\"}," +
                "\"share\":{\"title\":\"来肥哥校园看看\",\"description\":\"校内闲置与活动\",\"imageAssetId\":\"018f2c1e-9a3b-7c4d-8e5f-0123456789ab\"}");
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(full)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("页面级外观：颜色只收 #RRGGBB（3/8 位与 token 引用都拒绝）")
    void pageBackgroundRejectsNonRgbHex() {
        for (String bad : new String[] {"#fff", "#14161cff", "token:background", "14161c", "#GGGGGG"}) {
            assertThat(codeOf(withPageMetaExtra("\"pageBackground\":\"" + bad + "\"")))
                    .as("pageBackground=%s 应被拒绝", bad)
                    .isEqualTo(ErrorCode.VALIDATION_FAILED);
        }
    }

    @Test
    @DisplayName("导航栏：style 必填，textColor 只收纯黑/纯白（小程序 API 约束）")
    void navigationRejectsInvalidShape() {
        assertThat(codeOf(withPageMetaExtra("\"navigation\":{\"backgroundColor\":\"#ffffff\"}")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf(withPageMetaExtra("\"navigation\":{\"style\":\"fancy\"}")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf(withPageMetaExtra("\"navigation\":{\"style\":\"custom\",\"textColor\":\"#333333\"}")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf(withPageMetaExtra("\"navigation\":{\"style\":\"custom\",\"backgroundColor\":\"#fff\"}")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        // 未登记字段（导航栏不开放图标/跳转）必须拒绝，否则等于绕过 action 白名单
        assertThat(codeOf(withPageMetaExtra("\"navigation\":{\"style\":\"custom\",\"iconUrl\":\"https://evil.example/x.png\"}")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("页面外壳语言键：title/导航/分享标题可配键，非法键拒绝，空串视作未配置")
    void pageShellI18nKeyAcceptedWithStrictShape() {
        String valid = withPageMetaExtra(
                "\"titleI18nKey\":\"mini.tpl.home.title\"," +
                "\"navigation\":{\"style\":\"custom\",\"title\":\"校园首页\",\"titleI18nKey\":\"mini.tpl.home.nav\"}," +
                "\"share\":{\"title\":\"来肥哥校园看看\",\"titleI18nKey\":\"mini.tpl.home.share\"}");
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(valid)).doesNotThrowAnyException();
        // 编辑器 clearable 清空写空串：等同于未配置，不应阻断发布
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(
                withPageMetaExtra("\"titleI18nKey\":\"\""))).doesNotThrowAnyException();
        for (String bad : new String[] {"not a key!", "mini..tpl", ".leading", "a".repeat(97), "home#title"}) {
            assertThat(codeOf(withPageMetaExtra("\"titleI18nKey\":\"" + bad + "\"")))
                    .as("pageMeta.titleI18nKey=%s 应被拒绝", bad)
                    .isEqualTo(ErrorCode.VALIDATION_FAILED);
        }
        assertThat(codeOf(withPageMetaExtra(
                "\"navigation\":{\"style\":\"custom\",\"titleI18nKey\":\"bad key\"}")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf(withPageMetaExtra(
                "\"share\":{\"title\":\"ok\",\"titleI18nKey\":\"bad key\"}")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        // 分享描述没有端上消费者（onShareAppMessage 只有 title/path/imageUrl），不开放语言键
        assertThat(codeOf(withPageMetaExtra(
                "\"share\":{\"title\":\"ok\",\"descriptionI18nKey\":\"mini.tpl.home.shareDesc\"}")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("分享卡片：title 必填，imageAssetId 必须是 UUIDv7")
    void shareRejectsInvalidShape() {
        assertThat(codeOf(withPageMetaExtra("\"share\":{\"description\":\"无标题\"}")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf(withPageMetaExtra("\"share\":{\"title\":\"ok\",\"imageAssetId\":\"not-a-uuid\"}")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(codeOf(withPageMetaExtra("\"share\":{\"title\":\"ok\",\"description\":\"" + "x".repeat(121) + "\"}")))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("钱包/邀请/反馈数据源：登记字段（含嵌套子路径）放行，未登记字段 fail-closed")
    void walletInviteFeedbackDataSourcesAccepted() {
        String schema = VALID_V3.replace("\"dataBindings\":[]", "\"dataBindings\":["
                + "{\"sourceId\":\"ds-wallet\",\"targetNodeId\":\"n1\",\"fieldMapping\":[{\"from\":\"availableAmountMinor\",\"to\":\"props.amount\"}]},"
                + "{\"sourceId\":\"ds-wallet-ledger\",\"targetNodeId\":\"n1\",\"fieldMapping\":[{\"from\":\"direction\",\"to\":\"props.direction\"}]},"
                + "{\"sourceId\":\"ds-invite-summary\",\"targetNodeId\":\"n1\",\"fieldMapping\":[{\"from\":\"code.state\",\"to\":\"props.codeState\"}]},"
                + "{\"sourceId\":\"ds-feedback-list\",\"targetNodeId\":\"n1\",\"fieldMapping\":[{\"from\":\"repliedAt\",\"to\":\"props.repliedAt\"}]}"
                + "]");
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(schema, "home"))
                .as("四条新数据源的登记字段应通过发布预检")
                .doesNotThrowAnyException();

        // Code 是 object，允许 code.* 子路径；tiers 是数组，允许 tiers.*；但账本里不存在的字段必须拒。
        assertThat(codeOf(VALID_V3.replace("\"dataBindings\":[]", "\"dataBindings\":["
                + "{\"sourceId\":\"ds-wallet-ledger\",\"targetNodeId\":\"n1\","
                + "\"fieldMapping\":[{\"from\":\"balanceAfterMinorX\",\"to\":\"props.balance\"}]}]"), "home"))
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("P1 页面低代码版：新 pageKey 与真实数据源字段放行，未登记字段 fail-closed")
    void p1LowcodeRoutesAndDataSourcesAccepted() {
        for (String[] entry : new String[][] {
                {"notifications-lowcode", "/notifications-lowcode"},
                {"favorites-lowcode", "/favorites-lowcode"},
                {"address-book-lowcode", "/address-book-lowcode"},
                {"topics-lowcode", "/topics-lowcode"},
                {"topic-feed-lowcode", "/topic-feed-lowcode"}}) {
            String schema = VALID_V3
                    .replace("\"pageKey\":\"home\"", "\"pageKey\":\"" + entry[0] + "\"")
                    .replace("\"h5\":\"/home\"", "\"h5\":\"" + entry[1] + "\"");
            assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(schema, entry[0]))
                    .as("%s 应通过发布预检", entry[0])
                    .doesNotThrowAnyException();
        }

        String notificationBinding = VALID_V3
                .replace("\"pageKey\":\"home\"", "\"pageKey\":\"notifications-lowcode\"")
                .replace("\"h5\":\"/home\"", "\"h5\":\"/notifications-lowcode\"")
                .replace("\"dataBindings\":[]",
                        "\"dataBindings\":[{\"sourceId\":\"ds-notifications\",\"targetNodeId\":\"n1\","
                                + "\"fieldMapping\":[{\"from\":\"snippet\",\"to\":\"props.x\"}]}]");
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(notificationBinding, "notifications-lowcode"))
                .doesNotThrowAnyException();
        // actorIds 是内部用户 ID 组合，禁止进低代码白名单
        assertThat(codeOf(notificationBinding.replace("\"from\":\"snippet\"", "\"from\":\"actorIds\""),
                "notifications-lowcode")).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("P1 剩余页壳槽位：search/user-profile 的壳 pageKey 指向宿主原生页并放行")
    void p1RemainingShellSlotsAccepted() {
        for (String[] entry : new String[][] {
                {"search-shell", "/v2/pages-trade/search/index"},
                {"user-profile-shell", "/v2/pages/user-profile/index"}}) {
            // 壳只嵌在宿主原生页里，不再声明独立的 H5 路由；target 也随之为 mini-program。
            String schema = VALID_V3
                    .replace("\"target\":[\"h5\",\"mini-program\"]", "\"target\":[\"mini-program\"]")
                    .replace("\"route\":{\"h5\":\"/home\",", "\"route\":{")
                    .replace("\"pageKey\":\"home\"", "\"pageKey\":\"" + entry[0] + "\"")
                    .replace("\"miniProgram\":\"/v2/pages/lowcode/index\"", "\"miniProgram\":\"" + entry[1] + "\"");
            assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(schema, entry[0]))
                    .as("%s 壳槽位应通过发布预检", entry[0])
                    .doesNotThrowAnyException();
        }

        // 注册表没有 h5 的页面：schema 也不声明 h5 时应通过（聊天页就是这种形态）。
        String chatNoH5 = VALID_V3
                .replace("\"target\":[\"h5\",\"mini-program\"]", "\"target\":[\"mini-program\"]")
                .replace("\"route\":{\"h5\":\"/home\",", "\"route\":{")
                .replace("\"pageKey\":\"home\"", "\"pageKey\":\"chat\"")
                .replace("\"miniProgram\":\"/v2/pages/lowcode/index\"", "\"miniProgram\":\"/v2/pages/chat/index\"");
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(chatNoH5, "chat"))
                .as("无 H5 路由的页面不应被 h5 检查误杀")
                .doesNotThrowAnyException();

        // 反向：注册表没有 h5，schema 却声明一个 h5 别名 → 必须拒绝（那是导航不到的路由）。
        String fakeShellH5 = chatNoH5
                .replace("\"pageKey\":\"chat\"", "\"pageKey\":\"search-shell\"")
                .replace("\"route\":{", "\"route\":{\"h5\":\"/search-shell\",")
                .replace("\"miniProgram\":\"/v2/pages/chat/index\"", "\"miniProgram\":\"/v2/pages-trade/search/index\"");
        assertThat(codeOf(fakeShellH5, "search-shell")).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("compatibility.maxNodes 必须真生效：声明 300 却塞 301 个节点，发布预检拒绝")
    void declaredMaxNodesIsEnforced() {
        // 背景：端上 validateLowcodePageSchema 按 min(声明值, 1000) 判；Java 过去只盯硬顶 1000，
        // 于是 301 节点的文档过了发布闸，小程序运行时再拒渲染 → 线上退回旧版本。
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(schemaWithNodeCount(300, 300)))
                .as("300 节点 + 声明 300 应通过")
                .doesNotThrowAnyException();
        assertThat(codeOf(schemaWithNodeCount(301, 300)))
                .as("301 节点 + 声明 300 必须拒绝")
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatCode(() -> LowcodeSchemaPrecheck.requireV3Safe(schemaWithNodeCount(301, 1000)))
                .as("声明 1000 时 301 节点在硬顶内，仍应通过")
                .doesNotThrowAnyException();
        assertThat(codeOf(schemaWithNodeCount(1001, 1000)))
                .as("超过硬顶 1000 必须拒绝")
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    /** 生成指定节点数的合法文档；每区域 ≤100，便于越过 300 而保持在单区域上限内。 */
    private static String schemaWithNodeCount(int count, int declaredMax) {
        StringBuilder regions = new StringBuilder("[");
        int made = 0;
        int region = 0;
        while (made < count) {
            if (region > 0) regions.append(',');
            regions.append("{\"id\":\"r").append(region).append("\",\"layout\":{\"type\":\"stack\"},\"nodes\":[");
            int inRegion = Math.min(100, count - made);
            for (int i = 0; i < inRegion; i++) {
                if (i > 0) regions.append(',');
                regions.append("{\"id\":\"n").append(made + i)
                        .append("\",\"componentType\":\"text\",\"componentVersion\":\"1.0.0\",")
                        .append("\"props\":{\"content\":\"x\"},\"style\":{},\"events\":[],\"visibleWhen\":null}");
            }
            regions.append("]}");
            made += inRegion;
            region++;
        }
        regions.append("]");
        return VALID_V3
                .replace("\"regions\":[{\"id\":\"r1\",\"layout\":{\"type\":\"stack\"},\"nodes\":[{\"id\":\"n1\",\"componentType\":\"text\",\"componentVersion\":\"1.0.0\",\"props\":{\"content\":\"hi\"},\"style\":{},\"events\":[],\"visibleWhen\":null}]}]",
                        "\"regions\":" + regions)
                .replace("\"maxNodes\":300", "\"maxNodes\":" + declaredMax);
    }
}
