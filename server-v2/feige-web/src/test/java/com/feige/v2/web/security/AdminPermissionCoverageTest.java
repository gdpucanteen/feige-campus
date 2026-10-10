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
        return Path.of("..", "..", "packages", "api-contract", "openapi.yaml");
    }

    @Test
    @DisplayName("契约 /api/v2/admin/** 的每个操作都被注册表覆盖且键在目录内")
    void everyContractAdminOperationHasARegistryKey() throws Exception {
        Path contract = contractPath();
        if (!Files.exists(contract)) {
            return; // 非全仓检出（只有模块树）时静默跳过：本测试是覆盖不变量，不是契约解析器测试。
        }
        Map<String, java.util.Set<String>> operations = parseAdminOperations(contract);
        assertThat(operations).as("契约里必须解析得到管理端操作（解析器失效则本测试形同虚设）")
                .isNotEmpty();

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
