package com.feige.v2.bootstrap.security;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.feige.v2.infrastructure.ratelimit.RateLimitPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 契约声明的 {@code 429} ⇄ 出厂档位（{@code feige.v2.ratelimit.rules}）的对账（§81.4 第 1 行的那一半）。
 *
 * <p>为什么这条不需要先拍档位值：现读契约里有 8 条操作声明了 429，而出厂的 {@code rules} 是
 * {@code []}——那 8 条 429 是<b>声明而不可达</b>的响应。限档的具体数字要和 nginx 那 6 个 zone 一起定
 * （匿名请求按客户端 IP 计桶，校园在 NAT 后面共享出口地址，把 login 档压到 /auth/login 是可用性事故），
 * 但"缺口只能变小、不能悄悄变大"这件事不需要等口径。所以这里用的是仓内既有的<b>在册缺口</b>形状：
 * 未挂档的操作必须<b>恰好等于</b>下面那张登记表，多一条（新加限流声明却没挂档）红，
 * 少一条（档落地了却没把登记删掉）也红。
 *
 * <p>分母派生自契约，不派生自本测试的清单；读不到契约或解析成空集都必须红，不许长成一次干净绿灯。
 */
@DisplayName("限流：契约声明的 429 与出厂档位对账（缺口在册、只能变小）")
class RateLimitDeclarationCoverageTest {

    /** 路径键：2 空格缩进、以 {@code :} 收尾。 */
    private static final Pattern PATH_KEY = Pattern.compile("^  (/api/v2[^:]*):\\s*$");
    private static final Pattern VERB = Pattern.compile("^    (get|post|put|patch|delete|head):\\s*$");
    private static final Pattern CODE_429 = Pattern.compile("^        '429':");

    /**
     * 已登记为"声明 429 但今天没有档位"的缺口（取数那一刻：2026-10-11，本轮现扫 8 条）。
     * 每条都要写清为什么今天不挂，否则这张表就变成垃圾桶。
     */
    private static final Set<String> REGISTERED_UNRULED = Set.of(
            // 匿名按 IP 计桶：校园共用出口地址，档位值必须与 nginx 的 zone 一起定（§81.4 第 1 行）。
            "post /api/v2/auth/login",
            "get /api/v2/auth/captcha",
            "post /api/v2/auth/password-reset/challenge",
            "post /api/v2/auth/password-reset/confirm",
            // MFA 校验今天有 AdminMfaService 自己的票据计数，IP 档要不要再叠一层属同一口径。
            "post /api/v2/auth/mfa/verify",
            // 私信与收货码是登录态（按 actorId 计桶），容量待与 publish 档一并定。
            "post /api/v2/dm/conversations/{id}/messages",
            "post /api/v2/errand/orders/{id}/receipt-code",
            "post /api/v2/errand/orders/{id}/receipt-code/regenerate");

    /** surefire 工作目录 = 模块目录（server-v2/feige-bootstrap）。 */
    private static Path contractPath() {
        return Path.of("..", "..", "packages", "api-contract", "openapi.yaml").toAbsolutePath().normalize();
    }

    private static Path applicationYamlPath() {
        return Path.of("src", "main", "resources", "application.yml").toAbsolutePath().normalize();
    }

    /** 分母自证锚点：解析器读到的若不是同一份契约，contains 就先红，比"条数看着还行"更难蒙混。 */
    private static final List<String> DENOMINATOR_ANCHORS = List.of(
            "post /api/v2/auth/login", "get /api/v2/auth/captcha",
            "post /api/v2/auth/password-reset/challenge");

    @Test
    @DisplayName("每条声明 429 的操作：要么出厂就挂档，要么在在册缺口里（且在册缺口只能变小）")
    void everyDeclaredThrottleIsEitherRuledOrRegistered() throws IOException {
        Path contract = contractPath();
        assertThat(contract).as("分母来自这份契约；读不到就是判据丢了输入，不许当成通过（找的位置：%s）", contract)
                .exists();
        List<String> operations = parseRateLimitedOperations(contract);
        assertThat(operations).as("契约里必须解析得到声明 429 的操作").isNotEmpty();
        assertThat(operations).as("分母自证：本轮解析到 %d 条，且必须看得见这几条既有锚点", operations.size())
                .hasSizeGreaterThanOrEqualTo(8)
                .containsAll(DENOMINATOR_ANCHORS);
        assertThat(operations).as("同一条操作不许被数两次（解析器状态机漏归位就会重复）")
                .doesNotHaveDuplicates();

        List<ShippedRule> shipped = shippedRules();
        assertThat(unruled(operations, shipped))
                .as("未挂档的 429 操作必须恰好等于登记表：多一条=新加限流声明却没挂档也没登记，"
                        + "少一条=档已落地但登记没删（这张表只许变小）")
                .isEqualTo(REGISTERED_UNRULED);
    }

    @Test
    @DisplayName("出厂规则引用的档位名必须都在 RateLimitPolicy 目录里（今天只有首个请求才会响）")
    void shippedRuleScopesExistInTheCatalogue() throws IOException {
        List<ShippedRule> shipped = shippedRules();
        Set<String> catalogue = new LinkedHashSet<>();
        RateLimitPolicy.defaults().forEach(policy -> catalogue.add(policy.scope()));

        for (ShippedRule rule : shipped) {
            assertThat(catalogue)
                    .as("scope=%s 不在目录里：过滤器会在首个请求上抛 500，装配期就该红", rule.scope())
                    .contains(rule.scope());
        }
        // 目录非空的自证：判据不能因为"两边都读成空"而恒绿。
        assertThat(catalogue).as("档位目录本身要读得到（现读 %d 枚）", catalogue.size())
                .hasSizeGreaterThanOrEqualTo(10)
                .contains("login", "sms", "admin-write");
    }

    /** 合法形状：2 空格路径键 / 4 空格动词 / 8 空格状态码（逐行构造，不用文本块——文本块会按最小缩进整块剥）。 */
    private static final List<String> GOOD_YAML = List.of(
            "paths:",
            "  /api/v2/auth/login:",
            "    post:",
            "      responses:",
            "        '429': { $ref: '#/components/responses/RateLimited' }");

    @Test
    @DisplayName("判据有牙：形状一变就看不见 429；覆盖判定两向都能给答案；目录外档位被点名")
    void judgesAreFalsifiable(@TempDir Path dir) throws IOException {
        assertThat(parseRateLimitedOperations(write(dir, "good.yaml", GOOD_YAML)))
                .as("这一组缩进是解析器唯一的可见形状")
                .containsExactly("post /api/v2/auth/login");

        // 刀一：状态码多缩两层（等价于形状变了）⇒ 必须读成看不见，而不是悄悄少一条。
        List<String> shifted = mutate(GOOD_YAML, 4, "          '429': { $ref: '#/components/responses/RateLimited' }");
        assertThat(parseRateLimitedOperations(write(dir, "shifted.yaml", shifted)))
                .as("429 换形状后解析器读到 0 条——这正是「分母塌了必须是红」那条判据的输入")
                .isEmpty();

        // 刀二：动词多缩两层 ⇒ 同样看不见。
        List<String> verbShifted = mutate(GOOD_YAML, 2, "      post:");
        assertThat(parseRateLimitedOperations(write(dir, "verb.yaml", verbShifted))).isEmpty();

        // 覆盖判定必须两向都能给答案，不能恒 false。
        String path = "/api/v2/auth/login";
        assertThat(covered(List.of(new ShippedRule(path, "login")), "post " + path))
                .as("精确路径挂上档后必须判'已覆盖'").isTrue();
        assertThat(covered(List.of(new ShippedRule("/api/v2/auth/", "login")), "post " + path))
                .as("以 / 结尾按目录前缀匹配（与 V2RateLimitFilter.match 同一套语义）").isTrue();
        assertThat(covered(List.of(new ShippedRule("/api/v2/auth/loginX", "login")), "post " + path))
                .as("前缀不能串门").isFalse();

        // 等值判据本身有牙：两个方向各一刀，都走主判据同一个 unruled()，不在探针里另写一遍。
        List<String> declared = parseRateLimitedOperations(contractPath());
        Set<String> baseline = unruled(declared, List.of());
        assertThat(baseline).as("正对照：不挂任何档时，/auth/login 必须在缺口里（下一行的 doesNotContain 才有意义）")
                .contains("post /api/v2/auth/login");
        Set<String> oneLanded = unruled(declared, List.of(new ShippedRule("/api/v2/auth/login", "login")));
        assertThat(oneLanded).as("挂上档就必须从缺口里消失——否则'登记表只许变小'这条判据是恒真的").doesNotContain(
                "post /api/v2/auth/login");
        assertThat(oneLanded).hasSize(baseline.size() - 1);

        // 新加一条限流声明却既没挂档也没登记 ⇒ 必须多一条，并且红因里点名的就是它。
        List<String> withExtra = new ArrayList<>(declared);
        withExtra.add("post /api/v2/auth/imaginary-new-throttle");
        assertThat(unruled(withExtra, List.of())).contains("post /api/v2/auth/imaginary-new-throttle");

        // 目录外档位必须被抓出来。
        Set<String> catalogue = new LinkedHashSet<>();
        RateLimitPolicy.defaults().forEach(policy -> catalogue.add(policy.scope()));
        assertThat(catalogue).doesNotContain("logn");
        assertThat(catalogue).contains("login");
    }

    /** 换掉第 index 行；调用方给的必须是不同内容（本方法负责证明变异真的动了，防止"无效变异"）。 */
    private static List<String> mutate(List<String> source, int index, String replacement) {
        List<String> copy = new ArrayList<>(source);
        String before = copy.set(index, replacement);
        if (before.equals(replacement)) {
            throw new IllegalStateException("第 " + index + " 行的变异是空变异（新旧内容相同），这条探针什么都没判");
        }
        if (copy.equals(source)) {
            throw new IllegalStateException("变异后整份样本与原样本相同，探针无效");
        }
        return List.copyOf(copy);
    }

    private static Path write(Path dir, String name, List<String> lines) {
        return write(dir, name, String.join("\n", lines) + "\n");
    }

    // ------------------------------------------------------------------ 解析

    /** 逐行扫（这台机器的 classpath 没有 YAML 解析器：mvn dependency:tree 现读只有 jackson-dataformat-csv）。 */
    private static List<String> parseRateLimitedOperations(Path file) throws IOException {
        List<String> found = new ArrayList<>();
        String path = null;
        String verb = null;
        for (String line : Files.readAllLines(file)) {
            Matcher pathMatcher = PATH_KEY.matcher(line);
            if (pathMatcher.matches()) {
                path = pathMatcher.group(1);
                verb = null;
                continue;
            }
            Matcher verbMatcher = VERB.matcher(line);
            if (verbMatcher.matches()) {
                verb = verbMatcher.group(1);
                continue;
            }
            if (CODE_429.matcher(line).find() && path != null && verb != null) {
                found.add(verb + " " + path);
            }
        }
        return List.copyOf(found);
    }

    /** 出厂规则：读 application.yml 的 {@code feige.v2.ratelimit.rules}（形态是 4 空格键）。 */
    private static List<ShippedRule> shippedRules() throws IOException {
        Path yml = applicationYamlPath();
        assertThat(yml).as("出厂档位读不到就是判据丢了输入：%s", yml).exists();
        List<String> lines = Files.readAllLines(yml);
        int rulesAt = -1;
        for (int index = 0; index < lines.size(); index++) {
            if (lines.get(index).matches("^    ratelimit:\\s*$")) {
                rulesAt = index;
                break;
            }
        }
        assertThat(rulesAt).as("application.yml 里必须找得到 ratelimit 段").isNotNegative();
        int rulesLine = -1;
        for (int index = rulesAt + 1; index < lines.size(); index++) {
            if (lines.get(index).matches("^      rules:.*$")) {
                rulesLine = index;
                break;
            }
        }
        assertThat(rulesLine).as("ratelimit 段里必须找得到 rules 键（改成别的形状就要同步解析器，不许静默读空）")
                .isNotNegative();
        String inline = lines.get(rulesLine).replaceFirst("^      rules:\\s*", "").trim();
        List<ShippedRule> rules = new ArrayList<>();
        if (!inline.startsWith("[")) {
            throw new IllegalStateException("rules 只认流式内联形态（[] 或 [{path-prefix: …, scope: …}]），"
                    + "读到的是：" + inline);
        }
        // 路径捕获允许出现 {param}：早先用 [^,}]+ 会匹配不到 /api/v2/contents/{id}/comments 这类
        // 带路径参数的端点，整条被静默跳过——配置看着生效、对账却只数到无参数那几条。
        // 〔2026-10-13〕RateLimitShippedRulesTest 修同一处；那条的断言依赖条数，本条依赖缺口集合。
        Matcher entry = Pattern
                .compile("\\{\\s*path-prefix:\\s*([^,}]+(?:\\{[^}]*\\}[^,}]*)*)\\s*,\\s*scope:\\s*([^}]+)\\s*}")
                .matcher(inline);
        while (entry.find()) {
            rules.add(new ShippedRule(unquoteYamlScalar(entry.group(1).trim()),
                    unquoteYamlScalar(entry.group(2).trim())));
        }
        return List.copyOf(rules);
    }

    /**
     * 去掉 YAML 流式映射标量两侧的引号。
     *
     * <p>含 {@code {id}} 的路径值必须加引号才能被 SnakeYAML 解析（不加就是
     * {@code ParserException}：flow mapping 里 {@code {} 被当成嵌套映射}）；本类与
     * {@link RateLimitShippedRulesTest} 都用**手写正则**而非 YAML 解析器读配置，
     * 所以捕获到的是带引号的原文。按 YAML 标量引号规则还原真实取值，
     * 保证"配置侧必须引号、对账侧按语义比对"两件事互不干扰。
     */
    private static String unquoteYamlScalar(String raw) {
        if (raw.length() >= 2) {
            char first = raw.charAt(0);
            char last = raw.charAt(raw.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return raw.substring(1, raw.length() - 1).trim();
            }
        }
        return raw;
    }

    /** 覆盖判定：与 {@code V2RateLimitFilter.match} 同一套语义（目录前缀 or 精确路径）。 */
    private static boolean covered(List<ShippedRule> rules, String operation) {
        String path = operation.substring(operation.indexOf(' ') + 1);
        for (ShippedRule rule : rules) {
            String prefix = rule.pathPrefix();
            if (prefix.endsWith("/") ? path.startsWith(prefix) : path.equals(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** 主判据与可证伪探针共用同一个算法；探针不许自己 reimplement 一遍，否则证明的不是那条判据。 */
    private static Set<String> unruled(List<String> operations, List<ShippedRule> shipped) {
        Set<String> missing = new LinkedHashSet<>();
        for (String operation : operations) {
            if (!covered(shipped, operation)) {
                missing.add(operation);
            }
        }
        return missing;
    }

    private static Path write(Path dir, String name, String content) {
        try {
            Path file = dir.resolve(name);
            Files.writeString(file, content);
            return file;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private record ShippedRule(String pathPrefix, String scope) {
    }
}
