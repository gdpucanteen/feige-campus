package com.feige.v2.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 管理端看板日序列的动态表名/列名 ⇄ Flyway 迁移 DDL 一致性守卫（<b>不需要数据库</b>）。
 *
 * <p>为什么要这一条：{@code JooqAdminReadGateway#dailySeries} 用 jOOQ 动态名拼 SQL，例如
 * {@code dailyCount(scope, "newSessionCount", table(name("device_session")), "issued_at", from, to)}。
 * 表名与时刻列都是<b>字符串字面量</b>：编译器不查、jOOQ 不查、仓储单测用替身也不经 SQL。
 * 列名一旦漂移——历史上 {@code device_session} 被写成它从 V1 建表起就从来没有过的
 * {@code created_at}（它的时刻事实是 {@code issued_at}）——
 * {@code GET /api/v2/admin/stats/overview} 在真 MySQL 上就是 42S22 Unknown column，
 * 而整套单测全绿。本守卫把「动态 SQL 用到的列必须真实存在于迁移 DDL」变成一条
 * 在没有数据库的机器上也恒可跑、且会在写坏的那一刻就红的断言。
 *
 * <p>判据（每条红因行的第一个字段就是规则号）：
 * <ul>
 *   <li><b>R0 分母自证</b>：守卫对象源文件必须被真实读到；解析出的 dailyCount/dailySum 调用点 ≥ 5、
 *       展开后的 (表,列) 对 ≥ 6。解析不出任何一条必须红——「抓不到就算过」在这里不成立。</li>
 *   <li><b>R1 列存在</b>：每个 (表,列) 对必须落在「该表 CREATE TABLE 的列 ∪ 任意迁移里
 *       ALTER TABLE 该表 ADD COLUMN 的列」之内。</li>
 *   <li><b>R2 派生表落地</b>：常量形式的表实参（订单联合派生表 {@code ORDERS}）必须解析出真实的底层表，
 *       时间列在每个 UNION 分支的源表上都得存在；解析不到底层表就判红，不许静默空转。</li>
 *   <li><b>R3 前提钉死</b>：迁移目录确实被读到位（V* 文件数 ≥ 78、CREATE TABLE 表数 ≥ 60、
 *       ALTER ADD COLUMN 解析出的列 ≥ 150），且 {@code device_session} 的列集合含 {@code issued_at}
 *       且不含 {@code created_at}。</li>
 *   <li><b>R4 量具有牙</b>：同一套解析 + 判据必须在合成文本上抓出 {@code device_session.created_at}
 *       这个已知缺陷形状并判它红，同时不得把真实存在的 {@code device_session.issued_at} 误判为红。</li>
 * </ul>
 *
 * <p>可证伪探针（本条守卫不是假绿灯的现场证据，交付回报里附读数）：把网关里那条 {@code "issued_at"}
 * 临时改回 {@code "created_at"} 后重跑，第一红因必须是 R1 且点名 {@code device_session.created_at}；
 * 还原后必须绿。
 */
class AdminDailySeriesColumnGuardTest {

    /** 守卫对象：动态 SQL 的发出方。 */
    private static final String GATEWAY_RELATIVE_PATH =
            "feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqAdminReadGateway.java";

    /** dailyCount/dailySum 调用点：指标名与时刻列都是字符串字面量，表实参是 name("表") 或常量标识符。 */
    private static final Pattern DAILY_CALL = Pattern.compile(
            "daily(Count|Sum)\\(\\s*scope,\\s*\"([^\"]+)\"\\s*,\\s*"
                    + "(table\\(name\\(\"([^\"]+)\"\\)\\)|[A-Za-z_][A-Za-z0-9_]*)\\s*,\\s*\"([^\"]+)\"");

    private static final Pattern CREATE_TABLE = Pattern.compile(
            "CREATE TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?`?([a-z0-9_]+)`?\\s*\\(([\\s\\S]*?)\\n\\)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ALTER_TABLE = Pattern.compile(
            "ALTER TABLE\\s+`?([a-z0-9_]+)`?\\s*([\\s\\S]*?);", Pattern.CASE_INSENSITIVE);
    private static final Pattern ADD_CLAUSE = Pattern.compile(
            "ADD\\s+(?:COLUMN\\s+)?(?:IF\\s+NOT\\s+EXISTS\\s+)?`?([a-z0-9_]+)`?", Pattern.CASE_INSENSITIVE);
    private static final Pattern STRING_LITERAL = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern FROM_TARGET = Pattern.compile(
            "\\bfrom\\s+`?([a-z_][a-z0-9_]*)`?", Pattern.CASE_INSENSITIVE);

    /** 建表体/ALTER 体里不是列的开头词。 */
    private static final Set<String> CONSTRAINT_KEYWORDS =
            Set.of("primary", "unique", "key", "constraint", "index", "foreign", "fulltext", "spatial", "check");

    /** 一个动态 SQL 调用点（表实参可能是字面量表名，也可能是常量派生表）。 */
    private record CallSite(int line, String kind, String metric, String tableArg, String literalTable, String column) {
    }

    /** 落地后的一个 (表,列) 对：R1 的判据单位。 */
    private record Pair(int line, String metric, String table, String column, String origin) {
    }

    private static Map<String, Set<String>> catalog;
    private static Map<String, String> provenance;
    private static int migrationFileCount;
    private static int createTableCount;
    private static int alterAddedColumnCount;
    private static String gatewayText;

    // ---------------------------------------------------------------- R0

    @Test
    @DisplayName("R0 分母自证：源文件真读到了，调用点 ≥5 且展开后 (表,列) 对 ≥6")
    void denominatorIsNotVacuous() {
        String source = gatewaySource();
        List<CallSite> sites = parseCalls(source);
        List<Pair> pairs = resolvePairs(source, sites);

        System.out.println("[R0] guard target = " + GATEWAY_RELATIVE_PATH);
        System.out.printf("[R0] source read: chars=%d lines=%d%n", source.length(), lineOf(source, source.length()));
        System.out.printf("[R0] dailyCount/dailySum call sites = %d%n", sites.size());
        System.out.printf("[R0] resolved (table, column) pairs = %d%n", pairs.size());
        for (Pair pair : pairs) {
            System.out.printf("[R0]   line=%-4d metric=%-22s %s.%s  <- %s%n",
                    pair.line(), pair.metric(), pair.table(), pair.column(), pair.origin());
        }

        assertThat(sites)
                .as("R0 从 %s 只解析出 %d 条 dailyCount/dailySum 调用点（下限 5）：正则锚点错了或调用被改写，"
                        + "本守卫就会空转，必须红而不是算过", GATEWAY_RELATIVE_PATH, sites.size())
                .hasSizeGreaterThanOrEqualTo(5);
        assertThat(pairs)
                .as("R0 展开后只有 %d 个 (表,列) 对（下限 6，含派生表按 UNION 分支的展开）："
                        + "分母塌了等于没守卫", pairs.size())
                .hasSizeGreaterThanOrEqualTo(6);
    }

    // ---------------------------------------------------------------- R1

    @Test
    @DisplayName("R1 动态列必须存在于迁移 DDL：CREATE TABLE 列 ∪ 后续 ALTER TABLE ADD COLUMN 列")
    void dynamicColumnsExistInMigrationDdl() {
        String source = gatewaySource();
        for (Pair pair : resolvePairs(source, parseCalls(source))) {
            Set<String> columns = catalog.get(pair.table());
            assertThat(columns)
                    .as("R1 动态 SQL 引用了任何 V* 迁移里都建不出来的表：%s（行 %d, metric=%s, 出处=%s）",
                            pair.table(), pair.line(), pair.metric(), pair.origin())
                    .isNotNull();
            assertThat(columns)
                    .as("R1 未知列 %s.%s（行 %d, metric=%s, 出处=%s）：该列既不在该表 CREATE TABLE 里，"
                                    + "也不在后续任何迁移的 ALTER TABLE ADD COLUMN 里 ⇒ 真 MySQL 42S22 Unknown column。"
                                    + "该表现有时刻列见 catalog：%s",
                            pair.table(), pair.column(), pair.line(), pair.metric(), pair.origin(),
                            timeColumnsOf(pair.table()))
                    .contains(pair.column());
            System.out.printf("[R1] OK %s.%s (line=%d metric=%s) <- %s%n",
                    pair.table(), pair.column(), pair.line(), pair.metric(),
                    provenance.get(pair.table() + "." + pair.column()));
        }
    }

    // ---------------------------------------------------------------- R2

    @Test
    @DisplayName("R2 订单联合派生表必须落到真实底层表，两个 UNION 分支都得有这一列")
    void derivedUnionTablesAreGrounded() {
        String source = gatewaySource();
        List<Pair> derived = resolvePairs(source, parseCalls(source)).stream()
                .filter(pair -> pair.origin().startsWith("派生表"))
                .toList();

        List<String> underlyingTables = derived.stream().map(Pair::table).distinct().toList();
        System.out.printf("[R2] derived-table pairs = %d, underlying tables = %s%n",
                derived.size(), underlyingTables);

        assertThat(derived)
                .as("R2 没有任何调用点的表实参是常量派生表（ORDERS 那两条 dailyCount/dailySum）："
                        + "订单日序列这一格的列校验根本没被用上，判据覆盖面缩水就要红，不能默默少判")
                .isNotEmpty();
        assertThat(underlyingTables)
                .as("R2 订单派生表只解析出 %d 张底层表：secondhand_order 与 errand_order 两个 UNION 分支"
                        + "必须各自被判定，漏一边就是一次真库 42S22", underlyingTables.size())
                .hasSizeGreaterThanOrEqualTo(2);
        assertThat(derived)
                .as("R2 派生表底层表名不在迁移 catalog 里（解析器把别名/子查询当成了表名）")
                .allSatisfy(pair -> assertThat(catalog).containsKey(pair.table()));
    }

    // ---------------------------------------------------------------- R3

    @Test
    @DisplayName("R3 前提钉死：迁移目录被真实读到，且 device_session 有 issued_at 没有 created_at")
    void migrationsAreReallyReadAndBaselineColumnIsPinned() {
        ensureCatalog();
        System.out.printf("[R3] migration V*.sql files = %d, tables parsed = %d, "
                        + "CREATE TABLE blocks = %d, ALTER ADD COLUMN parsed = %d%n",
                migrationFileCount, createTableCount, catalog.size(), alterAddedColumnCount);

        assertThat(migrationFileCount)
                .as("R3 只读到 %d 个 V*__*.sql：迁移目录没被真实读到（路径错位/被 .gitignore 吃掉），"
                        + "本守卫的分母就是假的", migrationFileCount)
                .isGreaterThanOrEqualTo(78);
        assertThat(catalog.size())
                .as("R3 迁移 DDL 里只解析出 %d 张表（下限 60）：CREATE TABLE 解析通道空转", catalog.size())
                .isGreaterThanOrEqualTo(60);
        assertThat(alterAddedColumnCount)
                .as("R3 只解析出 %d 个 ALTER ADD COLUMN 列（下限 150）：后置迁移补的列没进 catalog，"
                        + "判据会把真实存在的列误判为缺失", alterAddedColumnCount)
                .isGreaterThanOrEqualTo(150);

        Set<String> sessions = catalog.get("device_session");
        assertThat(sessions)
                .as("R3 V1__v2_baseline.sql 里的 device_session 没解析出来")
                .isNotNull();
        assertThat(sessions)
                .as("R3 肯定性断言：device_session 的时刻事实列 issued_at 必须在 catalog 里——"
                        + "网关那三条 dailyCount/dailySum 用的就是它")
                .contains("issued_at");
        assertThat(sessions)
                .as("R3 前提：device_session 从 V1 建表起就没有 created_at（V9 的 ALTER 也没加），"
                        + "所以网关一旦写 created_at 就必须由 R1 判红")
                .doesNotContain("created_at");
    }

    // ---------------------------------------------------------------- R4

    @Test
    @DisplayName("R4 量具自检：已知缺陷形状必须判红，真实列必须判绿")
    void guardDetectsKnownDefectShape() {
        // 已知该红的形状：本仓库真实踩过的 device_session.created_at
        String defective = "rows.addAll(dailyCount(scope, \"newSessionCount\","
                + " table(name(\"device_session\")), \"created_at\", from, to));";
        List<CallSite> sites = parseCalls(defective);
        assertThat(sites)
                .as("R4 解析器在合成文本上抓到 %d 条调用点（应为 1）：正则锚点失效，真缺陷也照样抓不到",
                        sites.size())
                .hasSize(1);
        List<Pair> pairs = resolvePairs(defective, sites);
        assertThat(pairs)
                .as("R4 合成调用点没落地成 (表,列) 对：R1 的判据单位丢了")
                .hasSize(1);
        Pair probe = pairs.get(0);
        assertThat(probe.table() + "." + probe.column())
                .as("R4 合成文本解析结果不是点名的那对（量具自己读错了名字，后面判红也不可信）")
                .isEqualTo("device_session.created_at");
        assertThat(isMissing(probe))
                .as("R4 已知缺陷形状 device_session.created_at 必须被判据判为缺失；"
                        + "它不红就说明本守卫是假绿灯，当场删掉这条判据")
                .isTrue();

        // 正对照：真实存在的列不得误判，否则判据只是「什么都红」
        Pair grounded = new Pair(1, "newSessionCount", "device_session", "issued_at", "R4 self-test");
        assertThat(isMissing(grounded))
                .as("R4 正对照失败：device_session.issued_at 是迁移里的真实列却被判为缺失，"
                        + "说明 catalog 解析不足而非缺陷存在，R1 的红不能归因给被检对象")
                .isFalse();

        // 分母口径的证据：空文本抓 0 条 ⇒ 放行靠 R0 的下限，而不是靠「没红」
        assertThat(parseCalls("// no dynamic sql here"))
                .as("R4 空文本竟然解析出了调用点：正则过宽，R0 的分母数字没有意义")
                .isEmpty();
    }

    // ---------------------------------------------------------------- 解析与 catalog

    private static String gatewaySource() {
        if (gatewayText != null) {
            return gatewayText;
        }
        Path source = locate(GATEWAY_RELATIVE_PATH);
        // 文件不存在 ⇒ 红（AssertionError），不是跳过：跳过会让这条守卫在任何机器上恒绿
        assertThat(Files.isRegularFile(source))
                .as("R0 守卫对象源文件读不到：%s —— 本条守卫必须红，不许因为拿不到文件就默认通过", source)
                .isTrue();
        try {
            gatewayText = Files.readString(source);
        } catch (IOException ex) {
            throw new UncheckedIOException("R0 读取守卫对象失败: " + source, ex);
        }
        return gatewayText;
    }

    private static List<CallSite> parseCalls(String source) {
        List<CallSite> sites = new ArrayList<>();
        Matcher matcher = DAILY_CALL.matcher(source);
        while (matcher.find()) {
            sites.add(new CallSite(lineOf(source, matcher.start()), matcher.group(1), matcher.group(2),
                    matcher.group(3).trim(), matcher.group(4), matcher.group(5)));
        }
        return sites;
    }

    private static List<Pair> resolvePairs(String source, List<CallSite> sites) {
        ensureCatalog();
        List<Pair> pairs = new ArrayList<>();
        for (CallSite site : sites) {
            if (site.literalTable() != null) {
                pairs.add(new Pair(site.line(), site.metric(), site.literalTable(), site.column(),
                        "table(name(..)) 字面量"));
                continue;
            }
            String identifier = site.tableArg();
            Matcher declaration = Pattern.compile("Table<\\?>\\s+" + Pattern.quote(identifier) + "\\s*=\\s*")
                    .matcher(source);
            assertThat(declaration.find())
                    .as("R2 行 %d 的表实参 %s 既不是 table(name(\"..\")) 字面量，也在源文件里找不到 "
                            + "Table<?> 声明，无法确定它引用了哪些真实表", site.line(), identifier)
                    .isTrue();
            int start = declaration.end();
            int end = source.indexOf(';', start);
            assertThat(end)
                    .as("R2 派生表 %s 的声明找不到语句结束符，无法解析底层表", identifier)
                    .isNotNegative();
            String initializer = source.substring(start, end);
            Matcher literalTable = Pattern.compile("table\\(name\\(\\\"([a-zA-Z0-9_]+)\\\"\\)\\)")
                    .matcher(initializer);
            if (literalTable.find()) {
                pairs.add(new Pair(site.line(), site.metric(), literalTable.group(1), site.column(),
                        "常量表 " + identifier));
                continue;
            }
            List<String> underlying = fromTargets(joinStringLiterals(initializer));
            assertThat(underlying)
                    .as("R2 派生表 %s（行 %d）解析不到任何底层表 ⇒ 守卫在这个调用点空转，必须红",
                            identifier, site.line())
                    .isNotEmpty();
            for (String table : underlying) {
                pairs.add(new Pair(site.line(), site.metric(), table, site.column(), "派生表 " + identifier));
            }
        }
        return pairs;
    }

    private static boolean isMissing(Pair pair) {
        Set<String> columns = catalog.get(pair.table());
        return columns == null || !columns.contains(pair.column());
    }

    private static List<String> timeColumnsOf(String table) {
        Set<String> columns = catalog.get(table);
        if (columns == null) {
            return List.of();
        }
        return columns.stream().filter(column -> column.endsWith("_at") || column.endsWith("_time")).toList();
    }

    private static synchronized void ensureCatalog() {
        if (catalog != null) {
            return;
        }
        Map<String, Set<String>> tables = new LinkedHashMap<>();
        Map<String, String> origin = new LinkedHashMap<>();
        int createBlocks = 0;
        int alterColumns = 0;
        List<Path> files = migrationFiles();
        migrationFileCount = files.size();
        for (Path file : files) {
            String sql = stripComments(read(file));
            String name = file.getFileName().toString();
            Matcher create = CREATE_TABLE.matcher(sql);
            while (create.find()) {
                createBlocks++;
                Set<String> columns = tables.computeIfAbsent(create.group(1), key -> new LinkedHashSet<>());
                for (String column : createColumns(create.group(2))) {
                    if (columns.add(column)) {
                        origin.putIfAbsent(create.group(1) + "." + column, name + " CREATE TABLE");
                    }
                }
            }
            Matcher alter = ALTER_TABLE.matcher(sql);
            while (alter.find()) {
                Set<String> columns = tables.computeIfAbsent(alter.group(1), key -> new LinkedHashSet<>());
                Matcher add = ADD_CLAUSE.matcher(alter.group(2));
                while (add.find()) {
                    String column = add.group(1).toLowerCase(Locale.ROOT);
                    if (CONSTRAINT_KEYWORDS.contains(column)) {
                        continue;
                    }
                    alterColumns++;
                    if (columns.add(column)) {
                        origin.putIfAbsent(alter.group(1) + "." + column, name + " ALTER ADD COLUMN");
                    }
                }
            }
        }
        createTableCount = createBlocks;
        alterAddedColumnCount = alterColumns;
        provenance = origin;
        catalog = tables;
    }

    private static List<String> createColumns(String body) {
        List<String> columns = new ArrayList<>();
        for (String rawLine : body.split("\n")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("--") || line.startsWith(")")) {
                continue;
            }
            String first = line.split("[\\s(,]")[0].replace("`", "").toLowerCase(Locale.ROOT);
            if (first.isEmpty() || CONSTRAINT_KEYWORDS.contains(first)) {
                continue;
            }
            columns.add(first);
        }
        return columns;
    }

    private static List<String> fromTargets(String sql) {
        Set<String> tables = new LinkedHashSet<>();
        Matcher matcher = FROM_TARGET.matcher(sql);
        while (matcher.find()) {
            tables.add(matcher.group(1).toLowerCase(Locale.ROOT));
        }
        return List.copyOf(tables);
    }

    private static String joinStringLiterals(String javaText) {
        StringBuilder joined = new StringBuilder();
        Matcher matcher = STRING_LITERAL.matcher(javaText);
        while (matcher.find()) {
            joined.append(matcher.group(1));
        }
        return joined.toString();
    }

    private static String stripComments(String sql) {
        return sql.replaceAll("(?m)^\\s*--.*$", "");
    }

    private static int lineOf(String text, int index) {
        int line = 1;
        for (int i = 0; i < index; i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    private static String read(Path path) {
        try {
            return Files.readString(path);
        } catch (IOException ex) {
            throw new UncheckedIOException("R0 读取迁移脚本失败: " + path, ex);
        }
    }

    private static List<Path> migrationFiles() {
        Path dir = locate("feige-bootstrap/src/main/resources/db/migration");
        try (Stream<Path> stream = Files.list(dir)) {
            return stream.filter(path -> path.getFileName().toString().matches("V\\d+__.*\\.sql"))
                    .sorted(Comparator.comparingInt(AdminDailySeriesColumnGuardTest::versionOf))
                    .toList();
        } catch (IOException ex) {
            throw new UncheckedIOException("R0 迁移目录列举失败: " + dir, ex);
        }
    }

    private static int versionOf(Path path) {
        String name = path.getFileName().toString();
        return Integer.parseInt(name.substring(1, name.indexOf("__")));
    }

    /** 从仓库根或 server-v2 根逐级上溯定位模块内路径，与同目录既有迁移测试同一口径。 */
    private static Path locate(String moduleRelativePath) {
        Path cursor = Path.of("").toAbsolutePath();
        while (cursor != null) {
            Path candidate = cursor.resolve(moduleRelativePath);
            if (Files.exists(candidate)) {
                return candidate;
            }
            Path alternative = cursor.resolve("server-v2").resolve(moduleRelativePath);
            if (Files.exists(alternative)) {
                return alternative;
            }
            cursor = cursor.getParent();
        }
        throw new AssertionError("R0 定位失败：" + moduleRelativePath
                + " 既不在 server-v2 下也不在工作目录上层——守卫拿不到被检对象就必须红");
    }
}
