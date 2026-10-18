package com.feige.v2.bootstrap.security;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.feige.v2.infrastructure.ratelimit.RateLimitPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 出厂限流规则（2026-10-13 用户拍板启用）的交付层对账。
 *
 * <p>与 {@link RateLimitDeclarationCoverageTest} 分工不同：那条盯「契约声明 429 的操作要么挂档、
 * 要么在在册缺口登记表里，缺口只许变小」；本条盯的是**这批规则自身的形状与语义**——
 * ① 每条 scope 都在档位目录里（否则首个请求 500）；② 每条 path-prefix 精确命中一个真实端点，
 * 且前缀串不了门（{@code /api/v2/contents} 不许顺手覆盖 {@code /api/v2/contents/{id}/comments}）；
 * ③ 不出现以 {@code /} 结尾的目录前缀——那会把管理端与资金线一并卷进来，超出本次授权范围。
 *
 * <p>不派生自别的清单：规则直接从 application.yml 解析，锚点路径硬编码在这里。
 */
@DisplayName("限流：出厂规则对档位目录、端点精度、无目录前缀三向对账")
class RateLimitShippedRulesTest {

    private static final Pattern ENTRY =
            Pattern.compile("\\{\\s*path-prefix:\\s*([^,}]+(?:\\{[^}]*\\}[^,}]*)*)\\s*,\\s*scope:\\s*([^}]+)\\s*}");

    /** surefire 工作目录 = 模块目录（server-v2/feige-bootstrap）。 */
    private static Path applicationYamlPath() {
        return Path.of("src", "main", "resources", "application.yml").toAbsolutePath().normalize();
    }

    /** 解析出厂 rules；形态要求与 RateLimitDeclarationCoverageTest 保持一致（只认流式内联）。 */
    private static List<String[]> shipped() throws IOException {
        List<String> lines = Files.readAllLines(applicationYamlPath());
        String inline = null;
        for (String line : lines) {
            if (line.matches("^      rules:.*$")) {
                inline = line.replaceFirst("^      rules:\\s*", "").trim();
                break;
            }
        }
        assertThat(inline).as("application.yml 里必须找得到 ratelimit.rules 键").isNotNull();
        assertThat(inline).as("rules 只认流式内联形态（[] 或 [{path-prefix: …, scope: …}]），读到的是：%s", inline)
                .startsWith("[");
        List<String[]> rules = new ArrayList<>();
        Matcher entry = ENTRY.matcher(inline);
        while (entry.find()) {
            rules.add(new String[] {unquote(entry.group(1).trim()), unquote(entry.group(2).trim())});
        }
        return List.copyOf(rules);
    }

    /**
     * 去掉 YAML 标量两侧的引号。
     *
     * <p>含 {@code {id}} 的路径值在 YAML **流式映射**里必须加引号（不加引号时 {@code {}}
     * 会被当成嵌套 flow mapping 起始，SnakeYAML 直接 {@code ParserException}——application.yml
     * 连解析都过不去）。本测试的 {@link #ENTRY} 是手写正则、不是 YAML 解析器，
     * 所以捕获到的是带引号的原文；这里按 YAML 标量的引号规则还原出真实取值，
     * 让"配置侧必须引号、对账侧按语义比对"两件事各归其位。
     */
    private static String unquote(String raw) {
        if (raw.length() >= 2) {
            char first = raw.charAt(0);
            char last = raw.charAt(raw.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return raw.substring(1, raw.length() - 1).trim();
            }
        }
        return raw;
    }

    @Test
    @DisplayName("含 {id} 的路径值必须在 YAML 流式映射里加引号（否则 application.yml 解析不了）")
    void bracePathsAreQuotedInFlowMapping() throws IOException {
        List<String> lines = Files.readAllLines(applicationYamlPath());
        String inline = lines.stream().filter(line -> line.matches("^      rules:.*$"))
                .findFirst().map(line -> line.replaceFirst("^      rules:\\s*", "").trim()).orElseThrow();
        // 花括号出现在冒号后的裸标量位置上 ⇒ 必须被引号包裹，否则 SnakeYAML flow mapping 报错。
        Matcher brace = Pattern.compile("path-prefix:\\s*(\\S)").matcher(inline);
        while (brace.find()) {
            String candidate = brace.group(1);
            assertThat(candidate)
                    .as("含 {} 的花括号路径在流式映射里必须是引号标量，否则整份 application.yml 解析失败；"
                            + "读到裸起始字符：%s", candidate)
                    .isIn("\"", "'");
        }
        // 反向：确实存在至少一条带 {id} 的规则（否则这条守卫是空的）。
        assertThat(inline).as("登记里应有带 {id} 的端点，本条守卫才有对象").contains("{id}");
    }

    @Test
    @DisplayName("每条规则的 scope 都在 RateLimitPolicy 档位目录里（配错=首个请求 500）")
    void scopesExistInTheCatalogue() throws IOException {
        List<String> catalogue = RateLimitPolicy.defaults().stream().map(RateLimitPolicy::scope).toList();
        assertThat(shipped()).as("出厂规则不能为空：本轮按用户拍板启用").isNotEmpty();
        for (String[] rule : shipped()) {
            assertThat(catalogue).as("scope=%s 不在目录里", rule[1]).contains(rule[1]);
        }
    }

    @Test
    @DisplayName("没有以 / 结尾的目录前缀：不许整目录挂档把管理端/资金线卷进来")
    void noDirectoryPrefixRules() throws IOException {
        for (String[] rule : shipped()) {
            assertThat(rule[0]).as("目录前缀 rule=%s 会把 /api/v2/ 整片端点卷进同一档", rule[0])
                    .doesNotEndWith("/");
        }
    }

    @Test
    @DisplayName("规则精确命中本轮登记的论坛端点：7 条，且前缀不串门")
    void rulesAreExactEndpoints() throws IOException {
        List<String[]> rules = shipped();
        assertThat(rules).as("本轮登记的 7 条端点").hasSize(7);

        assertThat(rules).extracting(rule -> rule[0])
                .containsExactlyInAnyOrder(
                        "/api/v2/contents",
                        "/api/v2/feed",
                        "/api/v2/search/contents",
                        "/api/v2/contents/{id}/comments",
                        "/api/v2/reactions",
                        "/api/v2/contents/{id}/reports",
                        "/api/v2/comments/{id}/reports");

        // 前缀不串门：精确路径规则只应命中自身。
        List<String[]> exact = rules.stream().filter(rule -> !rule[0].endsWith("/")).toList();
        for (String[] rule : exact) {
            assertThat(matches(exact, rule[0])).as("精确路径 %s 必须命中自身", rule[0]).containsExactly(rule[1]);
        }
        assertThat(matches(exact, "/api/v2/contents/{id}/comments"))
                .as("发帖档不许顺手覆盖评论端点（两个不同档位）").containsExactly("comment");
        assertThat(matches(exact, "/api/v2/contentsX")).as("前缀不能串到不存在的兄弟路径").isEmpty();
    }

    @Test
    @DisplayName("scope 与档位语义匹配：写路径用低频档、读路径用高频档")
    void scopesMatchTiers() throws IOException {
        List<String[]> rules = shipped();
        // 写路径（publish/comment/report）容量必须小于读路径（feed/search/reaction）——
        // 与 RateLimitPolicy.defaults 的"越靠近写越紧"一致；这里钉住"没配错档"。
        int publishCapacity = capacityOf(rules, "/api/v2/contents");
        int commentCapacity = capacityOf(rules, "/api/v2/contents/{id}/comments");
        int feedCapacity = capacityOf(rules, "/api/v2/feed");
        assertThat(publishCapacity).as("发帖档应比信息流读档紧").isLessThan(feedCapacity);
        assertThat(commentCapacity).as("评论档应比信息流读档紧").isLessThan(feedCapacity);
    }

    private static int capacityOf(List<String[]> rules, String path) {
        String scope = rules.stream().filter(rule -> rule[0].equals(path)).findFirst().orElseThrow()[1];
        return RateLimitPolicy.defaults().stream().filter(policy -> policy.scope().equals(scope))
                .findFirst().orElseThrow().capacity();
    }

    /** 与 V2RateLimitFilter.match 同一套语义（前缀 / 结尾按目录，否则精确）。 */
    private static List<String> matches(List<String[]> rules, String path) {
        List<String> scopes = new ArrayList<>();
        for (String[] rule : rules) {
            String prefix = rule[0];
            if (prefix.endsWith("/") ? path.startsWith(prefix) : path.equals(prefix)) {
                scopes.add(rule[1]);
            }
        }
        return List.copyOf(scopes);
    }
}
