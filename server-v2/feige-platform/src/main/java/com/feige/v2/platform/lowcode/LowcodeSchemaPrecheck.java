package com.feige.v2.platform.lowcode;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.feige.v2.kernel.error.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 低代码 Page Schema v3 发布前红线预检（工程手册 §7.2 第 2/3 步的服务端执行点）。
 *
 * <p>只复核<b>与语言无关的红线</b>（任意代码注入、动作白名单、外链协议、数据源形态、
 * 租户参数、体积与节点上限）；组件 manifest/数据源字段/路由登记的白名单语义校验由
 * 共享契约包（packages/api-contract lowcode 模块）在编辑器与模板自检执行，
 * 两侧约束不得分叉，全量服务端镜像登记为已知缺口（见 docs/lowcode-platform-release-*.md）。
 *
 * <p>口径：<b>带 {@code schemaVersion} 字段的内容才按 v3 校验</b>；存量 v2 block 模型
 * （无该字段）直接放行，由既有页面管道负责。
 *
 * <p>位置纪律：本类原在 web 层（com.feige.v2.web.rest.lowcode），但 web 层架构门禁禁止
 * 依赖 Jackson ObjectMapper——schema 预检是平台能力而不是交付面职责，落在 platform 模块。
 */
public final class LowcodeSchemaPrecheck {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SUPPORTED_VERSION = "3.0";
    private static final int MAX_BYTES = 262144;
    private static final int MAX_NODES = 1000;
    private static final int MAX_REPORTED_ISSUES = 5;

    private static final Set<String> ACTION_WHITELIST = Set.of(
            "navigate", "login-gate", "open-modal", "copy-text", "call-phone",
            "share", "track-event", "native-business-action");

    private static final List<String> DANGEROUS_SUBSTRINGS = List.of(
            "javascript:", "vbscript:", "data:text/html", "<script");

    private static final Set<String> FORBIDDEN_PARAM_KEYS = Set.of(
            "tenantId", "schoolId", "school_id", "targetSchoolId");

    private static final Pattern PAGE_KEY = Pattern.compile("^[a-z0-9][a-z0-9-]{0,63}$");
    private static final Pattern SOURCE_ID = Pattern.compile("^ds-[a-z0-9][a-z0-9-]{0,62}$");

    private LowcodeSchemaPrecheck() {
    }

    /**
     * v3 红线校验：不通过抛 {@link ErrorCode#VALIDATION_FAILED}，消息携带最多 5 条问题。
     * 非对象 JSON 或缺少 schemaVersion 的存量内容直接放行。
     */
    public static void requireV3Safe(String schema) {
        if (schema == null || schema.isBlank()) {
            return;
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(schema);
        } catch (Exception ex) {
            throw ErrorCode.VALIDATION_FAILED.of("页面 Schema 不是合法 JSON: " + ex.getMessage());
        }
        if (root == null || !root.isObject()) {
            return;
        }
        JsonNode version = root.get("schemaVersion");
        if (version == null || !version.isTextual()) {
            return;
        }
        if (!SUPPORTED_VERSION.equals(version.asText())) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "schemaVersion " + version.asText() + " 不受支持（只支持 " + SUPPORTED_VERSION + "），升级必须走 schema migration");
        }

        List<String> issues = new ArrayList<>();
        JsonNode pageKey = root.get("pageKey");
        if (pageKey == null || !pageKey.isTextual() || !PAGE_KEY.matcher(pageKey.asText()).matches()) {
            issues.add("pageKey 形态非法");
        }
        if (schema.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            issues.add("Schema 序列化超过 " + MAX_BYTES + " 字节上限");
        }
        int nodes = countNodes(root.get("regions"));
        if (nodes > MAX_NODES) {
            issues.add("节点总数 " + nodes + " 超过硬上限 " + MAX_NODES);
        }
        scanDangerous(root, issues);
        checkActions(root.get("actions"), issues);
        checkDataBindings(root.get("dataBindings"), issues);

        if (!issues.isEmpty()) {
            String reported = String.join("；", issues.subList(0, Math.min(MAX_REPORTED_ISSUES, issues.size())));
            long more = issues.size() - Math.min(MAX_REPORTED_ISSUES, issues.size());
            throw ErrorCode.VALIDATION_FAILED.of("页面 v3 红线校验未通过（" + issues.size() + " 项）：" + reported
                    + (more > 0 ? " 等" : ""));
        }
    }

    private static int countNodes(JsonNode regions) {
        int total = 0;
        if (regions != null && regions.isArray()) {
            for (JsonNode region : regions) {
                JsonNode nodes = region.get("nodes");
                if (nodes != null && nodes.isArray()) {
                    total += nodes.size();
                }
            }
        }
        return total;
    }

    private static void scanDangerous(JsonNode node, List<String> issues) {
        if (node == null) {
            return;
        }
        if (node.isTextual()) {
            String lowered = node.asText().toLowerCase(Locale.ROOT);
            for (String needle : DANGEROUS_SUBSTRINGS) {
                if (lowered.contains(needle)) {
                    issues.add("包含被禁止的内容 \"" + needle + "\"");
                    return;
                }
            }
            return;
        }
        if (node.isContainerNode()) {
            for (Iterator<JsonNode> children = node.elements(); children.hasNext(); ) {
                scanDangerous(children.next(), issues);
            }
        }
    }

    private static void checkActions(JsonNode actions, List<String> issues) {
        if (actions == null || !actions.isArray()) {
            return;
        }
        for (JsonNode action : actions) {
            String id = textOr(action.get("id"), "?");
            JsonNode type = action.get("actionType");
            if (type == null || !type.isTextual() || !ACTION_WHITELIST.contains(type.asText())) {
                issues.add("动作 " + id + " 的 actionType 不在白名单内");
                continue;
            }
            JsonNode config = action.get("config");
            if (config == null || !config.isObject()) {
                continue;
            }
            if ("navigate".equals(type.asText()) && "external-link".equals(textOr(config.get("target"), ""))) {
                String url = textOr(config.get("externalUrl"), "");
                if (!url.startsWith("https://")) {
                    issues.add("动作 " + id + " 的外链必须 https");
                }
            }
            JsonNode params = config.get("params");
            if (params != null && params.isObject()) {
                for (Iterator<Map.Entry<String, JsonNode>> fields = params.fields(); fields.hasNext(); ) {
                    String key = fields.next().getKey();
                    if (FORBIDDEN_PARAM_KEYS.contains(key)) {
                        issues.add("动作 " + id + " 的参数 " + key + " 属于租户上下文，禁止通过页面参数传递");
                    }
                }
            }
        }
    }

    private static void checkDataBindings(JsonNode bindings, List<String> issues) {
        if (bindings == null || !bindings.isArray()) {
            return;
        }
        for (JsonNode binding : bindings) {
            JsonNode sourceId = binding.get("sourceId");
            if (sourceId == null || !sourceId.isTextual() || !SOURCE_ID.matcher(sourceId.asText()).matches()) {
                issues.add("数据绑定 sourceId 必须形如 ds-xxx（Schema 不允许写 URL）");
            }
        }
    }

    private static String textOr(JsonNode node, String fallback) {
        return node != null && node.isTextual() ? node.asText() : fallback;
    }
}
