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
            Pattern.compile("\\{\\s*path-prefix:\\s*([^,}]+(?:\\{[^}]*\\}[^,}]*)*)\\s*,\\s*scope:\\s*([^,}]+?)\\s*(?:,\\s*methods:\\s*\\[([^\\]]*)\\])?\\s*}");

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
            rules.add(new String[] {unquote(entry.group(1).trim()), unquote(entry.group(2).trim()),
                    entry.group(3) == null ? "" : entry.group(3).trim()});
        }
        return List.copyOf(rules);
    }

    /**
     * 脱引：application.yml 的 rules 是流式内联，值内含 {@code {}（路径参数）必须加引号才能过
     * SnakeYAML——见该行的防再犯注释。对账判据比的是**逻辑路径**，引号只是 YAML 语法，不参与语义。
     */
    private static String unquote(String value) {
        return value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")
                ? value.substring(1, value.length() - 1)
                : value;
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
    @DisplayName("规则精确命中本轮登记的端点：23 条，且前缀不串门")
    void rulesAreExactEndpoints() throws IOException {
        List<String[]> rules = shipped();
        assertThat(rules).as("auth 族 5 条 + 私信 1 条 + 论坛域 7 条 + 2026-10-15 资金域 4 条"
                + " + 2026-10-18 安全批次 3 条（课程评价/活动报名/媒体字节）"
                + " + 2026-10-30 认证面 2 条（微信无感登陆/注册）"
                + " + 2026-10-31 账号申诉 1 条（封禁态公开申诉，同样按 auth-recovery 限额）"
                + " + 2026-11-06 资金域 2 条（提现/二手单支付，methods=[POST] 只拦写方法）"
                + " + 二手 C 端写端点 19 条（按 HTTP 方法匹配）").hasSize(44);

        assertThat(rules).extracting(rule -> rule[0])
                .containsExactlyInAnyOrder(
                        "/api/v2/auth/login",
                        "/api/v2/auth/mfa/verify",
                        "/api/v2/auth/captcha",
                        "/api/v2/auth/password-reset/challenge",
                        "/api/v2/auth/password-reset/confirm",
                        "/api/v2/auth/wechat/session",
                        "/api/v2/auth/register",
                        "/api/v2/dm/conversations/{id}/messages",
                        "/api/v2/contents",
                        "/api/v2/feed",
                        "/api/v2/search/contents",
                        "/api/v2/contents/{id}/comments",
                        "/api/v2/reactions",
                        "/api/v2/contents/{id}/reports",
                        "/api/v2/comments/{id}/reports",
                        "/api/v2/payments/{id}/refund",
                        "/api/v2/secondhand/orders/{id}/refund",
                        "/api/v2/errand/orders/{id}/pay",
                        "/api/v2/wallet/top-up",
                        "/api/v2/courses/{courseId}/ratings",
                        "/api/v2/activities/{activityId}/signups",
                        "/api/v2/media/{id}/bytes",
                        // 2026-10-31 账号申诉（封禁态无法登录）：与 auth-recovery 同档，防按学号枚举
                        "/api/v2/account-appeals",
                        // 2026-11-06 资金域收口（频控 method 维度首批使用方）：只拦写方法
                        "/api/v2/withdrawals",
                        "/api/v2/secondhand/orders/{id}/pay",
                        // 2026-11-25 二手 C 端写端点：同一模板按 method 分档，GET/管理端不命中。
                        "/api/v2/secondhand/listings",
                        "/api/v2/secondhand/listings/{id}",
                        "/api/v2/secondhand/listings/{id}",
                        "/api/v2/secondhand/listings/{id}/remove",
                        "/api/v2/secondhand/listings/{id}/relist",
                        "/api/v2/secondhand/listings/{id}/confirm-on-sale",
                        "/api/v2/secondhand/listings/{id}/sold-offline",
                        "/api/v2/secondhand/listings/{id}/comments",
                        "/api/v2/secondhand/listing-comments/{id}",
                        "/api/v2/secondhand/listings/{id}/offers",
                        "/api/v2/secondhand/offers/{id}/accept",
                        "/api/v2/secondhand/offers/{id}/reject",
                        "/api/v2/secondhand/offers/{id}/cancel",
                        "/api/v2/secondhand/sellers/{id}/follow",
                        "/api/v2/secondhand/sellers/{id}/follow",
                        "/api/v2/secondhand/listings/{id}/want",
                        "/api/v2/secondhand/listings/{id}/want",
                        "/api/v2/secondhand/listings/{id}/reports",
                        "/api/v2/secondhand/listings/{id}/inquire");

        // 前缀不串门：精确路径规则只应命中自身。
        List<String[]> exact = rules.stream().filter(rule -> !rule[0].endsWith("/")).toList();
        for (String[] rule : exact) {
            assertThat(matches(exact, rule[0])).as("精确路径 %s 必须只命中自身（同路径多 method 可同档重复）", rule[0])
                    .containsOnly(rule[1]);
        }
        assertThat(matches(exact, "/api/v2/contents/{id}/comments"))
                .as("发帖档不许顺手覆盖评论端点（两个不同档位）").containsExactly("comment");
        assertThat(matches(exact, "/api/v2/contentsX")).as("前缀不能串到不存在的兄弟路径").isEmpty();

        // 2026-10-15 回归：带 {id} 的规则必须命中**真实 URI**。此前镜像语义只有精确相等，
        // 模板规则对 /api/v2/contents/42/comments 这类真实请求永不命中——配置绿着、端点裸奔。
        assertThat(matches(exact, "/api/v2/contents/42/comments"))
                .as("评论模板必须命中真实 URI").containsExactly("comment");
        assertThat(matches(exact, "/api/v2/payments/pay_123/refund"))
                .as("退款模板必须命中真实 URI").containsExactly("refund");
        assertThat(matches(exact, "/api/v2/errand/orders/ord_9/pay"))
                .as("支付模板必须命中真实 URI").containsExactly("pay");
        assertThat(matches(exact, "/api/v2/wallet/top-upX")).as("精确路径不串兄弟").isEmpty();
        assertThat(matches(exact, "/api/v2/contents//comments")).as("空参数段不许命中").isEmpty();
        assertThat(matches(exact, "/api/v2/contents/42/comments/99")).as("参数段不许跨 /").isEmpty();
    }

    @Test
    @DisplayName("二手 C 端写端点精确挂档；GET/管理端不被同规则误伤")
    void secondhandWriteEndpointsAreRuled() throws IOException {
        assertRule(shipped(), "/api/v2/secondhand/listings", "publish", "POST");
        assertRule(shipped(), "/api/v2/secondhand/listings/{id}", "publish", "PATCH");
        assertRule(shipped(), "/api/v2/secondhand/listings/{id}/remove", "publish", "POST");
        assertRule(shipped(), "/api/v2/secondhand/listings/{id}/relist", "publish", "POST");
        assertRule(shipped(), "/api/v2/secondhand/listings/{id}/confirm-on-sale", "publish", "POST");
        assertRule(shipped(), "/api/v2/secondhand/listings/{id}/sold-offline", "publish", "POST");
        assertRule(shipped(), "/api/v2/secondhand/listings/{id}", "publish", "DELETE");
        assertRule(shipped(), "/api/v2/secondhand/listings/{id}/reports", "report", "POST");
        assertRule(shipped(), "/api/v2/secondhand/listings/{id}/want", "reaction", "POST");
        assertRule(shipped(), "/api/v2/secondhand/listings/{id}/want", "reaction", "DELETE");
        assertRule(shipped(), "/api/v2/secondhand/listings/{id}/comments", "comment", "POST");
        assertRule(shipped(), "/api/v2/secondhand/listing-comments/{id}", "comment", "DELETE");
        assertRule(shipped(), "/api/v2/secondhand/listings/{id}/offers", "publish", "POST");
        assertRule(shipped(), "/api/v2/secondhand/offers/{id}/accept", "publish", "POST");
        assertRule(shipped(), "/api/v2/secondhand/offers/{id}/reject", "publish", "POST");
        assertRule(shipped(), "/api/v2/secondhand/offers/{id}/cancel", "publish", "POST");
        assertRule(shipped(), "/api/v2/secondhand/sellers/{id}/follow", "reaction", "POST");
        assertRule(shipped(), "/api/v2/secondhand/sellers/{id}/follow", "reaction", "DELETE");
        assertRule(shipped(), "/api/v2/secondhand/listings/{id}/inquire", "dm-send", "POST");
        assertThat(shipped()).noneMatch(rule -> rule[0].startsWith("/api/v2/admin/"));
    }

    private static void assertRule(List<String[]> rules, String path, String scope, String methods) {
        assertThat(rules).as("缺少二手写端点限流: %s %s", methods, path)
                .anySatisfy(rule -> {
                    assertThat(rule[0]).isEqualTo(path);
                    assertThat(rule[1]).isEqualTo(scope);
                    assertThat(rule[2]).isEqualTo(methods);
                });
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

    /**
     * 与 V2RateLimitFilter.match 同一套语义（目录前缀 / 路径模板 / 精确路径）。
     *
     * <p>2026-10-15 补齐模板分支：此前镜像只有"目录 or 精确"两态，而过滤器对带 {{@code {id}}}
     * 的规则本来就匹配不到真实 URI——镜像照抄了一个有缺陷的语义，两边一起绿。
     */
    private static List<String> matches(List<String[]> rules, String path) {
        List<String> scopes = new ArrayList<>();
        for (String[] rule : rules) {
            String prefix = rule[0];
            if (prefix.endsWith("/")) {
                if (path.startsWith(prefix)) {
                    scopes.add(rule[1]);
                }
            } else if (!prefix.contains("{")) {
                if (path.equals(prefix)) {
                    scopes.add(rule[1]);
                }
            } else {
                String[] segments = prefix.split("/", -1);
                String[] parts = new String[segments.length];
                for (int index = 0; index < segments.length; index++) {
                    String segment = segments[index];
                    parts[index] = segment.length() >= 2 && segment.startsWith("{") && segment.endsWith("}")
                            ? "[^/]+"
                            : java.util.regex.Pattern.quote(segment);
                }
                if (java.util.regex.Pattern.compile(String.join("/", parts)).matcher(path).matches()) {
                    scopes.add(rule[1]);
                }
            }
        }
        return List.copyOf(scopes);
    }
}
