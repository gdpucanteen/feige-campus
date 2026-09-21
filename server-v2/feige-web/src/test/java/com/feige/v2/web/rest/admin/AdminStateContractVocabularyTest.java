package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.feige.v2.platform.port.OperationAuditGateway;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 值域的第二道闸：{@link AdminStateVocabulary} 必须与<b>契约里的枚举</b>逐字、逐序相等，
 * 而且管理端那几个行 schema 的 {@code state} 字段必须真的指向这些枚举。
 *
 * <p>为什么在 Java 侧读 YAML 而不是让门禁脚本静态解析 Java：左边这一半有几条是<b>算出来的</b>
 * （{@code names(ContentStatus.values())}、两台订单状态机的并集），脚本读不出值；
 * 而枚举/反射在测试进程里就是现成的值。契约 ⇄ 前端那一半由
 * {@code scripts/v2/check-contract-sync.mjs} 的 F 段守着。三段接成一条链：
 * 领域常量 → 服务端值域 → 契约枚举 → 页面下拉，每一段都有一处会失败的核对。
 *
 * <p>读不到文件、解析不到枚举块都<b>直接失败</b>：一个"读不到就当通过"的契约核对比没核对更坏，
 * 它会在台账里留下一条绿灯。
 */
class AdminStateContractVocabularyTest {

    /** subject → 契约里那枚枚举名（顺序固定，便于失败信息可读）。 */
    private static final Map<String, String> ENUM_FOR_SUBJECT = ordered(
            "content", "AdminContentState",
            "announcement", "AdminAnnouncementState",
            "page", "AdminPageState",
            "activity", "AdminActivityState",
            "rating", "AdminRatingState",
            "feedback", "AdminFeedbackState",
            "order", "AdminOrderState");

    /** 管理端行视图 schema → 它的 state 该指向哪枚枚举（筛选侧与响应侧不许两套词汇）。 */
    private static final Map<String, String> ENUM_FOR_RECORD = ordered(
            "AdminContentRecord", "AdminContentState",
            "Announcement", "AdminAnnouncementState",
            "PageTemplate", "AdminPageState",
            "Activity", "AdminActivityState",
            "Rating", "AdminRatingState",
            "Feedback", "AdminFeedbackState",
            "AdminOrderRecord", "AdminOrderState",
            "Board", "AdminBoardState");

    /**
     * 审计日志那条不参与 subject 登记表对账：它的 {@code state} 是门禁结论，由 Spring 直接绑
     * 端口枚举 {@code OperationAuditGateway.StateFilter}（上一条用例钉那条），不是"某一列可按值筛"。
     */
    private static final String AUDIT_STATE_ROUTE = "/api/v2/admin/audit-logs";

    @Test
    @DisplayName("服务端值域 = 契约枚举：逐字且逐序（顺序就是下拉的显示顺序）")
    void vocabularyMatchesContractEnums() throws IOException {
        Map<String, List<String>> enums = enumBlocks(readContract());
        for (Map.Entry<String, String> entry : ENUM_FOR_SUBJECT.entrySet()) {
            List<String> declared = enums.get(entry.getValue());
            assertThat(declared).as("契约里没有 %s —— 枚举块没被解析到（判据本身要能失败）", entry.getValue())
                    .isNotNull();
            assertThat(AdminStateVocabulary.domainOf(entry.getKey()))
                    .as("%s 的服务端值域与契约 %s 不一致", entry.getKey(), entry.getValue())
                    .containsExactlyElementsOf(declared);
        }
    }

    @Test
    @DisplayName("管理端每个行 schema 的 state 字段都 $ref 到那一列自己的枚举")
    void adminRecordsPointAtTheirOwnEnums() throws IOException {
        String yaml = readContract();
        for (Map.Entry<String, String> entry : ENUM_FOR_RECORD.entrySet()) {
            assertThat(stateRefOf(yaml, entry.getKey()))
                    .as("%s.state 的取值域", entry.getKey())
                    .isEqualTo("#/components/schemas/" + entry.getValue());
        }
    }

    @Test
    @DisplayName("公开读路径那枚有损枚举没有被管理端复用；board 的推导态可显示不可筛")
    void publicVocabularyStaysPublic() throws IOException {
        Map<String, List<String>> enums = enumBlocks(readContract());
        // ContentState 仍然服务公开 Content/Comment（那是折叠过的五值词汇，不归本切片管）
        assertThat(enums.get("ContentState"))
                .as("公开读路径的折叠词汇还在，但管理端一条都不许指过去")
                .contains("PENDING_REVIEW", "FOLDED", "REMOVED");
        for (String enumName : ENUM_FOR_RECORD.values()) {
            assertThat(enumName).as("管理端行视图的枚举名").startsWith("Admin");
        }
        // board 的 state 由 active 位推导：只有两格，而且没有对应的筛选参数（网关会响亮拒绝）
        assertThat(enums.get("AdminBoardState")).containsExactly("ACTIVE", "INACTIVE");
        assertThat(AdminStateVocabulary.domainOf("board")).isEmpty();
    }

    /**
     * 审计结论的筛选值域：它不挂在 {@link AdminStateVocabulary} 上（那一类是"某个 subject 的 state 列"），
     * 而是由 Spring 直接把参数绑到端口枚举 {@code OperationAuditGateway.StateFilter}。
     * 值域仍然要逐字逐序对上一遍，否则契约写四格、服务端只收三格，管理员按第四格筛就是 400。
     */
    @Test
    @DisplayName("审计结论筛选值域 = 端口枚举 StateFilter；响应侧只多一格登记过的 FAILED")
    void auditFilterStateMatchesThePortEnum() throws IOException {
        String yaml = readContract();
        List<String> declared = enumBlocks(yaml).get("AdminAuditFilterState");
        assertThat(declared).as("契约里没有 AdminAuditFilterState 枚举块（判据本身要能失败）").isNotNull();
        assertThat(declared)
                .as("契约筛选侧 ⇄ 服务端端口枚举")
                .containsExactlyElementsOf(names(OperationAuditGateway.StateFilter.values()));

        List<String> response = inlineStateEnum(yaml, "AuditLog");
        assertThat(response).as("筛选侧的每一格都必须读得回来").containsAll(declared);
        List<String> extra = new ArrayList<>(response);
        extra.removeAll(declared);
        assertThat(extra).as("响应侧多出的格子必须在此点名：多一格就意味着多一种「为什么筛不了」要写清")
                .containsExactly("FAILED");
    }

    /**
     * 登记表的<b>键集</b>也要对账，不只是值。
     *
     * <p>多登记一个 subject（比如给 user 挂上内容的值域）不会让任何一条现有筛选变错，所以值对账
     * 看不见它；它等于单方面宣布"这一列可按值筛"，而那一列能不能筛由网关的 {@code filterable}
     * 判据决定。两边各自演进的结果是一格"边界放行、网关拒绝"的值域——管理员收到 400，
     * 而 400 的文案还念着一个服务端根本不认的 subject。这里拿契约当裁判：
     * 带 state 参数的管理端列表路由 ⇄ 登记表键集，多一格少一格都红。
     */
    @Test
    @DisplayName("登记表键集 = 契约里真的按 state 筛的那批 subject（audit-logs 走 StateFilter，另判）")
    void registeredSubjectsMatchContractStateRoutes() throws IOException {
        Map<String, String> routeToEnum = stateFilterRoutes(readContract());
        assertThat(routeToEnum).as("一枚 state 查询参数都没解析到——正则与契约写法脱节了").isNotEmpty();
        Map<String, String> enumToSubject = new LinkedHashMap<>();
        ENUM_FOR_SUBJECT.forEach((subject, enumName) -> enumToSubject.put(enumName, subject));

        List<String> fromContract = new ArrayList<>();
        for (Map.Entry<String, String> route : routeToEnum.entrySet()) {
            if (AUDIT_STATE_ROUTE.equals(route.getKey())) {
                continue;
            }
            String subject = enumToSubject.get(route.getValue());
            assertThat(subject)
                    .as("%s 的 state 参数指向 %s，那枚枚举没有对应的服务端登记项：新接一条筛选要同时登记 subject",
                            route.getKey(), route.getValue())
                    .isNotNull();
            fromContract.add(subject);
        }
        // 豁免不能是死的：审计那条路由若哪天不再带 state 参数，这条豁免就得跟着删
        assertThat(routeToEnum).as("豁免名单里的路由必须真的还带 state 参数").containsKey(AUDIT_STATE_ROUTE);
        assertThat(fromContract)
                .as("契约按 state 筛的 subject 与 AdminStateVocabulary 的登记键集")
                .containsExactlyInAnyOrderElementsOf(AdminStateVocabulary.registeredSubjects());
    }

    // ------------------------------------------------------------------ 读契约

    /** 从模块目录或仓库根往上找契约；<b>找不到就抛</b>，不返回 null 让用例假绿。 */
    private static String readContract() throws IOException {
        Path cursor = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (Path dir = cursor, up = null; dir != null && !dir.equals(up); up = dir, dir = dir.getParent()) {
            Path candidate = dir.resolve("packages").resolve("api-contract").resolve("openapi.yaml");
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate);
            }
        }
        throw new AssertionError("找不到 packages/api-contract/openapi.yaml（从 " + cursor
                + " 往上找）——契约核对不能因为读不到文件就跳过");
    }

    /** {@code Name:\n  type: string\n  enum: [A, B]} 形状 ⇒ 枚数名 → 值列表（保持声明顺序）。 */
    private static Map<String, List<String>> enumBlocks(String yaml) {
        Map<String, List<String>> blocks = new LinkedHashMap<>();
        Matcher matcher = Pattern.compile("(?m)^ {4}(\\w+):\\n {6}type: string\\n {6}enum: \\[([^\\]]*)\\]")
                .matcher(yaml);
        while (matcher.find()) {
            List<String> values = new ArrayList<>();
            for (String token : matcher.group(2).split(",")) {
                if (!token.isBlank()) {
                    values.add(token.trim());
                }
            }
            blocks.put(matcher.group(1), List.copyOf(values));
        }
        assertThat(blocks).as("一枚枚举都没解析到——正则与契约写法脱节了").isNotEmpty();
        assertThat(blocks).as("契约里至少该有管理端这七枚枚举").containsKeys(ENUM_FOR_SUBJECT.values()
                .toArray(String[]::new));
        return blocks;
    }

    /** 在某个 schema 块里找 {@code state: { $ref: ... }}；块边界是下一个"四空格开头的键"。 */
    private static String stateRefOf(String yaml, String schemaName) {
        String block = schemaBlock(yaml, schemaName);
        Matcher ref = Pattern.compile("state: \\{ \\$ref: '([^']+)' \\}").matcher(block);
        assertThat(ref.find()).as("%s 里找不到 state 的 $ref（块=%s）".formatted(schemaName, block.trim())).isTrue();
        return ref.group(1);
    }

    /** 某个 schema 的 {@code state} 若是**内联**枚举（不是 $ref），按声明顺序读出它的取值。 */
    private static List<String> inlineStateEnum(String yaml, String schemaName) {
        Matcher inline = Pattern.compile("(?m)^ {8}state:\\n {10}type: string\\n {10}enum: \\[([^\\]]*)\\]")
                .matcher(schemaBlock(yaml, schemaName));
        assertThat(inline.find())
                .as("%s.state 不是「内联枚举」形状：契约改写了写法，这条判据就得跟着改，不能默默返回空", schemaName)
                .isTrue();
        List<String> values = new ArrayList<>();
        for (String token : inline.group(1).split(",")) {
            if (!token.isBlank()) {
                values.add(token.trim());
            }
        }
        return List.copyOf(values);
    }

    /**
     * 契约里带 state 查询参数的管理端列表路由 ⇒ 路由 → 该参数的枚举名。
     *
     * <p>只认本仓库那 8 条的统一形状（{@code - name: state / in: query / required: false /
     * schema: { $ref }}）；写法换了就一枚都解析不到，调用方那条"空分母"断言会当场失败——
     * 一个静默返回空集的契约核对比没有核对更坏。
     */
    private static Map<String, String> stateFilterRoutes(String yaml) {
        // 块边界必须是**所有**顶层路径，不只管理端那几条：只匹配 /admin/ 的话，
        // 一条管理端路由的块会一路吞掉中间的公开路由，把公开列表的 state 参数记到管理端头上
        // （本机实测：/api/v2/admin/schools/{id}/access-policy 认领了 /api/v2/errand/orders 的 ErrandOrderState）
        Matcher anchor = Pattern.compile("(?m)^ {2}(/api/v2/[^:]+):\\n").matcher(yaml);
        List<String> paths = new ArrayList<>();
        List<Integer> blockStarts = new ArrayList<>();
        while (anchor.find()) {
            paths.add(anchor.group(1));
            blockStarts.add(anchor.start());
        }
        Pattern state = Pattern.compile("- name: state\\n\\s+in: query\\n\\s+required: false\\n"
                + "\\s+schema: \\{ \\$ref: '#/components/schemas/(\\w+)' \\}");
        Map<String, String> routes = new LinkedHashMap<>();
        for (int index = 0; index < paths.size(); index++) {
            if (!paths.get(index).startsWith("/api/v2/admin/")) {
                continue;
            }
            int from = blockStarts.get(index);
            int to = index + 1 < paths.size() ? blockStarts.get(index + 1) : yaml.length();
            Matcher matcher = state.matcher(yaml.substring(from, to));
            while (matcher.find()) {
                routes.put(paths.get(index), matcher.group(1));
            }
        }
        return routes;
    }

    /** schema 块的边界：从 {@code ^    Name:} 到下一个"四空格开头的键"。 */
    private static String schemaBlock(String yaml, String schemaName) {
        Matcher anchor = Pattern.compile("(?m)^ {4}" + schemaName + ":\\n").matcher(yaml);
        assertThat(anchor.find()).as("契约里没有 schema %s", schemaName).isTrue();
        int from = anchor.end();
        // 属性行是 8 空格缩进，所以"换行 + 恰好 4 空格 + 非空格"才是下一个 schema 的起点
        Matcher next = Pattern.compile("(?m)\\n {4}[^ ]").matcher(yaml);
        int end = next.find(from) ? next.start() : yaml.length();
        return yaml.substring(from, end);
    }

    private static List<String> names(Enum<?>[] values) {
        return List.of(values).stream().map(Enum::name).toList();
    }

    private static Map<String, String> ordered(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            map.put(pairs[index], pairs[index + 1]);
        }
        // 不套 Map.copyOf：它会打乱声明顺序，失败信息就变成随机顺序了
        return java.util.Collections.unmodifiableMap(map);
    }
}
