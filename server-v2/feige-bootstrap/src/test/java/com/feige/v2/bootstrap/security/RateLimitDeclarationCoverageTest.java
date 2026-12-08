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
 * <p>为什么这条判据当初不需要先拍档位值：契约里有 8 条操作声明了 429，而当时的出厂 {@code rules} 是
 * {@code []}——那 8 条 429 是<b>声明而不可达</b>的响应。限档的具体数字要和 nginx 那 6 个 zone 一起定
 * （匿名请求按客户端 IP 计桶，校园在 NAT 后面共享出口地址，把 login 档压到 /auth/login 是可用性事故），
 * 但"缺口只能变小、不能悄悄变大"这件事不需要等口径。所以这里用的是仓内既有的<b>在册缺口</b>形状：
 * 未挂档的操作必须<b>恰好等于</b>下面那张登记表，多一条（新加限流声明却没挂档）红，
 * 少一条（档落地了却没把登记删掉）也红。
 *
 * <p>2026-10-18：登记表清零。auth 登录族 5 条挂档出册（login / captcha / auth-recovery 三档，
 * 取值推导见 {@code RateLimitPolicy.defaults()} 行内注释），私信发送挂 dm-send 档，
 * 两条跑腿收货码从"缺口"改归 {@link #DOMAIN_LOCKED_429}——它们的 429 是领域锁定，不是限流。
 * 这个分类改动是重点：把"该挂没挂"和"不该挂"分开，只有前者才需要登记表。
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
     * 声明 429 但**语义不是限流器发的**那一类：跑腿收货码的核销与重签。
     *
     * <p>它们的 429 来自领域自己的预算，不是令牌桶：
     * <ul>
     *   <li>{@code POST /errand/orders/{id}/receipt-code} —— 连续失败锁定
     *       （{@code ERRAND_RECEIPT_CODE_LOCKED}，契约里带"剩余尝试次数"）；</li>
     *   <li>{@code POST /errand/orders/{id}/receipt-code/regenerate} —— 重签冷却期。</li>
     *   <li>{@code POST /dm/messages/forward} —— 目标商品会话的催问间隔及每日首联上限。</li>
     *   <li>{@code POST /secondhand/orders/{id}/handoff/issue} —— 面交码重签冷却期。</li>
     * </ul>
     * 契约把两者 {@code $ref} 到同一个 {@code RateLimited} 响应形状，于是它们看起来和"被限流器拒掉"
     * 长得一样。但给它们挂令牌桶没有意义：领域已经在**每次失败**上计数并锁定，令牌桶只是在
     * 锁定之外再叠一层"多久能试一次"，既不能更快挡住爆破，还会让"改错一位码想立刻重输"的正常
     * 用户撞上一个没有业务解释的 429。所以它们是豁免，不是缺口。
     *
     * <p>豁免本身有两道约束（否则这张表就成了"把红项藏起来"的地方）：
     * ① 每条必须真在契约的 429 清单里（{@link #exemptionsAreRealAndUnruled}）；
     * ② 每条都不许被出厂规则覆盖——一旦有人给它挂了档，豁免就该删掉，而不是两边都留着。
     */
    private static final Set<String> DOMAIN_LOCKED_429 = Set.of(
            "post /api/v2/errand/orders/{id}/receipt-code",
            "post /api/v2/errand/orders/{id}/receipt-code/regenerate",
            "post /api/v2/dm/messages/forward",
            "post /api/v2/secondhand/orders/{id}/handoff/issue");

    /**
     * 已登记为"声明 429 但今天没有档位"的缺口（取数那一刻：2026-10-18，本轮现扫 0 条）。
     *
     * <p>2026-10-18 清零：auth 登录族 5 条挂档出册（login / captcha / auth-recovery 三档，
     * 取值推导见 {@code RateLimitPolicy.defaults()} 行内注释），私信发送挂 dm-send 档，
     * 两条跑腿收货码归入 {@link #DOMAIN_LOCKED_429}（领域锁定，不是限流缺口）。
     *
     * <p>这张表**允许重新变长**——但只能为了让"新加限流声明却没挂档"有一条显式登记的路。
     * 每条都要写清为什么今天不挂，否则它就退化成垃圾桶。
     */
    private static final Set<String> REGISTERED_UNRULED = Set.of();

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
    @DisplayName("每条声明 429 的操作：出厂挂档 / 领域锁定豁免 / 在册缺口，三者必居其一")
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
        Set<String> missing = new LinkedHashSet<>(unruled(operations, shipped));
        // 领域锁定豁免是"不该挂档"，与"该挂没挂"是两件事：混在一张表里会让后者被前者的理由掩护。
        missing.removeAll(DOMAIN_LOCKED_429);
        assertThat(missing)
                .as("未挂档且不属于领域锁定豁免的 429 操作必须恰好等于登记表：多一条=新加限流声明"
                        + "却没挂档也没登记，少一条=档已落地但登记没删（这张表只许变小）")
                .isEqualTo(REGISTERED_UNRULED);
    }

    @Test
    @DisplayName("领域锁定豁免有牙：必须真声明了 429，且一旦被出厂规则覆盖就必须删豁免")
    void exemptionsAreRealAndUnruled() throws IOException {
        List<String> operations = parseRateLimitedOperations(contractPath());
        List<ShippedRule> shipped = shippedRules();

        assertThat(operations).as("豁免项必须真的在契约的 429 清单里，否则这条豁免是在空转（路径写错/操作已删）")
                .containsAll(DOMAIN_LOCKED_429);
        for (String exempt : DOMAIN_LOCKED_429) {
            assertThat(covered(shipped, exempt))
                    .as("%s 已被出厂规则覆盖：领域锁定之外又挂了令牌桶，豁免与规则只能留一个", exempt)
                    .isFalse();
        }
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
        // 2026-10-15：模板规则必须按真实 URI 判定覆盖，否则"挂档了"是假的。
        assertThat(covered(List.of(new ShippedRule("/api/v2/contents/{id}/comments", "comment")),
                "post /api/v2/contents/42/comments"))
                .as("模板规则命中真实 URI").isTrue();
        assertThat(covered(List.of(new ShippedRule("/api/v2/contents/{id}/comments", "comment")),
                "post /api/v2/contents/42/reports"))
                .as("模板不串兄弟端点").isFalse();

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
                .compile("\\{\\s*path-prefix:\\s*([^,}]+(?:\\{[^}]*\\}[^,}]*)*)\\s*,\\s*scope:\\s*([^,}]+?)\\s*(?:,\\s*methods:\\s*\\[([^\\]]*)\\])?\\s*}")
                .matcher(inline);
        while (entry.find()) {
            rules.add(new ShippedRule(unquote(entry.group(1).trim()), unquote(entry.group(2).trim())));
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

    /** 覆盖判定：与 {@code V2RateLimitFilter.match} 同一套语义（目录前缀 / 路径模板 / 精确路径）。 */
    private static boolean covered(List<ShippedRule> rules, String operation) {
        String path = operation.substring(operation.indexOf(' ') + 1);
        for (ShippedRule rule : rules) {
            if (matchesPath(rule.pathPrefix(), path)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 目录前缀 / 路径模板（{@code {param}} 段匹配单个非空 path segment）/ 精确路径。
     *
     * <p>2026-10-15 补齐模板分支：此前镜像只有"目录 or 精确"两态，带 {{@code {id}}} 的已挂规则
     * （如 {@code /api/v2/contents/{id}/comments}）在真实 URI 上从未命中，镜像照抄了这个缺陷语义。
     */
    private static boolean matchesPath(String prefix, String path) {
        if (prefix.endsWith("/")) {
            return path.startsWith(prefix);
        }
        if (!prefix.contains("{")) {
            return path.equals(prefix);
        }
        String[] segments = prefix.split("/", -1);
        String[] parts = new String[segments.length];
        for (int index = 0; index < segments.length; index++) {
            String segment = segments[index];
            parts[index] = segment.length() >= 2 && segment.startsWith("{") && segment.endsWith("}")
                    ? "[^/]+"
                    : Pattern.quote(segment);
        }
        return Pattern.compile(String.join("/", parts)).matcher(path).matches();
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
