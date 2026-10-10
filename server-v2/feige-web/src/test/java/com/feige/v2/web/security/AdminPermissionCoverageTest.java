package com.feige.v2.web.security;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.feige.v2.identity.application.AdminPermissionCatalog;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 细粒度 RBAC 的**覆盖不变量**（V72 的"每个功能一个子权限"承诺，钉成机器判定）：
 *
 * <p>解析 {@code packages/api-contract/openapi.yaml} 里每一条 {@code /api/v2/admin/**} 操作
 * （方法 + 路径模板），断言注册表对它命中的权限键<b>非 null</b>。没被规则覆盖的管理端路径
 * 会静默落回粗闸——那不是漏洞，但等于这个功能没有子权限、无法被自定义角色分配，
 * 与"每个功能一个子权限"的产品承诺直接矛盾。新加管理端路由时忘登记记表，这条测试会点名。
 *
 * <p>YAML 解析刻意用行级正则而不是引依赖：本测试只对"路径键 + 其下的方法动词"有兴趣，
 * 两种形状在契约里有稳定缩进约定（2 空格路径键 / 4 空格方法动词）。
 */
@DisplayName("管理端注册表覆盖不变量：契约每条 /admin 操作都有权限键")
class AdminPermissionCoverageTest {

    private static final Pattern PATH_KEY = Pattern.compile("^  (/api/v2/admin[^:]*):\\s*$");
    private static final Pattern METHOD = Pattern.compile("^    (get|post|put|patch|delete):\\s*$");

    /** surefire 工作目录 = 模块目录（server-v2/feige-web），契约在全仓检出里有固定相对位置。 */
    private static Path contractPath() {
        return Path.of("..", "..", "packages", "api-contract", "openapi.yaml").toAbsolutePath().normalize();
    }

    /**
     * 分母自证用锚点：这几条是既有管理端面里最稳的三条，解析器读到的若不是同一份契约，
     * contains 就先红，比"条数看着还行"更难蒙混。
     */
    private static final java.util.List<String> DENOMINATOR_ANCHORS = java.util.List.of(
            "/api/v2/admin/contents", "/api/v2/admin/users", "/api/v2/admin/stats/overview");

    /**
     * 读契约并自证分母。旧写法是 {@code if (!Files.exists(contract)) return;} —— 契约读不到、
     * 被改名、或只在模块树里跑，三种都长成一次绿灯而这条测试从此什么都不判。现在三条都必须是红，
     * 并把实际找过的绝对路径打进消息里。
     */
    static Map<String, java.util.Set<String>> loadAdminOperations(Path contract) throws Exception {
        assertThat(contract)
                .as("覆盖不变量的分母来自这份契约；读不到就是门禁丢了输入，不许当成通过（找的位置：%s）", contract)
                .exists();
        Map<String, java.util.Set<String>> operations = parseAdminOperations(contract);
        assertThat(operations).as("契约里必须解析得到管理端操作（解析器失效则本测试形同虚设）")
                .isNotEmpty();
        assertThat(operations.keySet())
                .as("分母自证：本轮解析到 %d 条 /api/v2/admin 路径，既不能塌成零星几条，也必须看得见这几条既有锚点",
                        operations.size())
                .hasSizeGreaterThanOrEqualTo(40)
                .containsAll(DENOMINATOR_ANCHORS);
        return operations;
    }

    @Test
    @DisplayName("契约 /api/v2/admin/** 的每个操作都被注册表覆盖且键在目录内")
    void everyContractAdminOperationHasARegistryKey() throws Exception {
        Map<String, java.util.Set<String>> operations = loadAdminOperations(contractPath());


        var missing = new TreeMap<String, String>();
        var unknownKeys = new TreeMap<String, String>();
        for (Map.Entry<String, java.util.Set<String>> operation : operations.entrySet()) {
            String template = operation.getKey().replaceAll("\\{[^}]*}", "{}");
            for (String method : operation.getValue()) {
                String key = AdminPermissionInterceptor.requiredKey(method.toUpperCase(), template);
                if (key == null) {
                    missing.put(method.toUpperCase() + " " + operation.getKey(),
                            "未命中任何注册表规则，自定义角色无法分配此功能");
                } else if (!AdminPermissionCatalog.isKnownKey(key)) {
                    unknownKeys.put(method.toUpperCase() + " " + operation.getKey(), key);
                }
            }
        }
        assertThat(missing).as("以下管理端操作没有子权限（加注册表规则 + 目录键，或明确论证走粗闸）")
                .isEmpty();
        assertThat(unknownKeys).as("注册表引用了目录外的键").isEmpty();
    }

    @Test
    @DisplayName("分母自证的牙：契约缩进形状一变解析器就看不见操作（所以「塌成 0」只能靠上一条喊红）")
    void parserIsSensitiveToContractShape(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        Map<String, java.util.Set<String>> wellIndented = parseAdminOperations(
                writeSample(dir, "good.yaml", "  /api/v2/admin/contents:\n    get:\n"));
        assertThat(wellIndented).as("2 空格路径键 + 4 空格方法动词是解析器唯一的可见形状").hasSize(1);
        assertThat(wellIndented.get("/api/v2/admin/contents")).containsExactly("get");

        // 同一件事换成 4 空格路径键（有人把 paths 整块重排缩进就是这个形状）⇒ 解析器必须一条都看不见。
        // 这条就是上一条里"分母塌了"那发的已知该红靶子：没有它，40 那个下限与锚点都只是装饰。
        assertThat(parseAdminOperations(
                writeSample(dir, "bad.yaml", "    /api/v2/admin/contents:\n      get:\n")))
                .as("路径键缩进一变就归零 ⇒ 契约形状改了时必须由分母断言喊红，而不是静默少判")
                .isEmpty();
    }

    @Test
    @DisplayName("分母自证的牙：契约不在位必须是红（旧写法在这里 return，等于把这条测试静默关掉）")
    void missingContractIsNullSkipButRed() {
        Path bogus = Path.of("..", "..", "packages", "api-contract", "__pbcheck-absent__.yaml");
        assertThatThrownBy(() -> loadAdminOperations(bogus))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("覆盖不变量的分母")
                // 消息里必须带上实际找过的位置，否则接手的人还得自己猜它看的是哪儿。
                .hasMessageContaining("pbcheck-absent");
    }

    private static Path writeSample(Path dir, String name, String body) throws Exception {
        Path file = dir.resolve(name);
        Files.writeString(file, body);
        return file;
    }

    /** 行级解析：2 空格缩进的 admin 路径键 + 其块内 4 空格缩进的方法动词。 */
    static Map<String, java.util.Set<String>> parseAdminOperations(Path contract) throws Exception {
        Map<String, java.util.Set<String>> operations = new LinkedHashMap<>();
        String currentPath = null;
        for (String line : Files.readAllLines(contract)) {
            Matcher pathMatcher = PATH_KEY.matcher(line);
            if (pathMatcher.matches()) {
                currentPath = pathMatcher.group(1);
                operations.putIfAbsent(currentPath, new java.util.LinkedHashSet<>());
                continue;
            }
            if (line.startsWith("  /") || line.startsWith("components:")) {
                currentPath = null;
            }
            if (currentPath == null) {
                continue;
            }
            Matcher methodMatcher = METHOD.matcher(line);
            if (methodMatcher.matches()) {
                operations.get(currentPath).add(methodMatcher.group(1));
            }
        }
        return operations;
    }
}
