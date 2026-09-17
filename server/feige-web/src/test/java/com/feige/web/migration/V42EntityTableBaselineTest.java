package com.feige.web.migration;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V42: 实体表基线补齐（C-8 类问题根治）防漂移哨兵
 *
 * 根因回顾（v7-r1 V7-R1-1 / audit C-8 同族）: 实体声明了 @TableName，但
 * V1~V41 / sharding / docker init 全部 DDL 路径都没有对应 CREATE TABLE，
 * 全新空库经 Flyway 安装后相关表缺失，Mapper 一经调用即 Table doesn't exist。
 * V38（bbs_remind/bbs_score_record）、V39（bbs_lottery_participant 列）是
 * 同根因的点状修复，V42 一次性收口全部"活跃实体"缺表。
 *
 * 本哨兵做三件事（无法在单测环境起 MySQL，按 V39 迁移测试先例做结构校验）:
 * 1. 全库扫描 @TableName 实体 × 全部 DDL 路径 CREATE TABLE，断言差集
 *    ⊆ "死代码候选"白名单（零 Mapper/Service 引用、只报告不建表的实体），
 *    且白名单保持最小（表已建/实体已删即须移出白名单）——新增实体忘建表
 *    会在此处失败，防止 C-8 再次漂移；
 * 2. 断言 V42 覆盖本次差集全集（26 表）且全部 IF NOT EXISTS 幂等、含 PK；
 * 3. 逐实体列核对: V42 每张表的 DDL 必须包含该实体全部 @TableId/@TableField
 *    声明列（@TableField(exist=false) 除外）——实体加字段必须同步本迁移。
 */
@DisplayName("V42 实体表基线补齐 防漂移哨兵")
class V42EntityTableBaselineTest {

    private static String v42;
    private static String v45;
    private static String v60;
    private static String u42;
    private static Path repoRoot;

    /** V42 必须建基线的表全集 = "活跃实体"差集（26 表，新增须同步 V42 与本清单） */
    private static final List<String> V42_BASELINE_TABLES = List.of(
            // 用户域
            "bbs_info_card", "bbs_userschool",
            // 内容域
            "bbs_inform", "bbs_vote",
            // 社交域
            "bbs_activityowner", "bbs_check_record", "bbs_clock_in_activity",
            "bbs_clock_in_record", "bbs_invite_lottery", "bbs_invite_participant",
            "bbs_lottery_activity", "bbs_lottery_prize", "bbs_party_kind",
            "bbs_subscription_count", "bbs_user_rating",
            // 运营域
            "bbs_adv", "bbs_operation_record", "bbs_popupnoremind",
            // 评分域
            "bbs_rating_category", "bbs_rating_object", "bbs_ratinglike",
            // 交易域
            "bbs_second_hand_chat",
            // 跑腿域
            "task_order", "task_order_applicant",
            // 报名活动
            "sign_up_activity",
            // 代码模板示例
            "template");

    /**
     * "死代码候选"白名单（35）: 实体存在但全库（src/main）无任何 Mapper/Service
     * 引用链，运行期不会下发 SQL，故不建表，仅在此登记防漂移。
     * 维护规则: 实体被接入引用链 → 必须先补 DDL（新迁移）并把表移出本清单；
     * 实体被删除 → 同步删除清单条目。清单保持最小集合。
     */
    private static final List<String> DEAD_CODE_CANDIDATE_TABLES = List.of(
            "bbs_advsignup", "bbs_aiagentrecord", "bbs_aisearchrecord",
            "bbs_aitokenchangerecord", "bbs_cate", "bbs_commentkeyword",
            "bbs_contentkeyword", "bbs_cozedataset", "bbs_cozedocument",
            "bbs_crossschoolcontent", "bbs_focusban", "bbs_focussearchrecord",
            "bbs_group_member", "bbs_loginstatistics", "bbs_mark",
            "bbs_partychatlog", "bbs_ragschoolconfig", "bbs_raguploadlog",
            "bbs_schoolcampus", "bbs_schoolinfo", "bbs_searchrecord",
            "bbs_secondhandrider", "bbs_shorturl", "bbs_taskchat", "bbs_token",
            "bbs_useradv", "bbs_usercontent", "bbs_userinfocard", "bbs_userorder",
            "bbs_userphone", "bbs_userrecord", "bbs_usersecondhand", "bbs_usertag",
            "secondhand_item");

    private static final Pattern TABLE_NAME_PATTERN =
            Pattern.compile("@TableName\\(\\s*\"([^\"]+)\"");

    private static final Pattern CREATE_TABLE_PATTERN = Pattern.compile(
            "(?i)CREATE\\s+TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?`?(?:[A-Za-z0-9_]+\\.)?`?([A-Za-z0-9_]+)`?\\s*\\(");

    @BeforeAll
    static void loadMigrationsAndRepo() throws IOException {
        repoRoot = resolveRepoRoot();
        v42 = Files.readString(repoRoot
                .resolve("server/feige-web/src/main/resources/db/migration/V42__entity_table_baseline.sql"),
                StandardCharsets.UTF_8);
        v45 = Files.readString(repoRoot
                .resolve("server/feige-web/src/main/resources/db/migration/V45__secondhand_offer_idempotency.sql"),
                StandardCharsets.UTF_8);
        v60 = Files.readString(repoRoot
                .resolve("server/feige-web/src/main/resources/db/migration/V60__clock_in_activity_soft_delete.sql"),
                StandardCharsets.UTF_8);
        u42 = Files.readString(repoRoot
                .resolve("server/feige-web/src/main/resources/db/migration/rollback/U42__rollback_entity_table_baseline.sql"),
                StandardCharsets.UTF_8);
    }

    /** 从测试工作目录向上定位仓库根（含 server/feige-web 迁移目录） */
    private static Path resolveRepoRoot() {
        Path dir = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        while (dir != null) {
            if (Files.exists(dir.resolve("server/feige-web/src/main/resources/db/migration"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("未找到仓库根（缺少 server/feige-web/src/main/resources/db/migration）");
    }

    /** 扫描 src/main 全部 @TableName 实体 → 表名集合（含所在文件路径映射） */
    private static Map<String, Path> scanEntityTableFiles() throws IOException {
        Map<String, Path> tableFiles = new LinkedHashMap<>();
        for (String module : List.of("feige-service", "feige-web")) {
            Path root = repoRoot.resolve("server").resolve(module).resolve("src/main/java");
            try (Stream<Path> walk = Files.walk(root)) {
                walk.filter(p -> p.toString().endsWith(".java")).forEach(p -> {
                    try {
                        String src = Files.readString(p, StandardCharsets.UTF_8);
                        Matcher m = TABLE_NAME_PATTERN.matcher(src);
                        while (m.find()) {
                            tableFiles.putIfAbsent(m.group(1), p);
                        }
                    } catch (IOException e) {
                        throw new IllegalStateException("读取实体失败: " + p, e);
                    }
                });
            }
        }
        return tableFiles;
    }

    /** 汇总全部 DDL 路径的 CREATE TABLE 表名集合（Flyway V* + sharding + docker init） */
    private static Set<String> scanDdlTables() throws IOException {
        Set<String> tables = new HashSet<>();
        Path migrationDir = repoRoot.resolve("server/feige-web/src/main/resources/db/migration");
        List<Path> sqlFiles = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(migrationDir)) {
            walk.filter(p -> {
                String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
                return (name.matches("v\\d+__.+\\.sql") || name.startsWith("v_sharding")) && name.endsWith(".sql");
            }).forEach(sqlFiles::add);
        }
        Path dockerInit = repoRoot.resolve("docker/mysql/init");
        if (Files.isDirectory(dockerInit)) {
            try (Stream<Path> walk = Files.walk(dockerInit)) {
                walk.filter(p -> p.toString().endsWith(".sql")).forEach(sqlFiles::add);
            }
        }
        for (Path file : sqlFiles) {
            String src = Files.readString(file, StandardCharsets.UTF_8);
            Matcher m = CREATE_TABLE_PATTERN.matcher(src);
            while (m.find()) {
                tables.add(m.group(1).toLowerCase(Locale.ROOT));
            }
        }
        return tables;
    }

    /** 从实体源码提取全部真实映射列（@TableId/@TableField 声明列；exist=false 不算） */
    private static List<String> extractEntityColumns(String entitySource) {
        List<String> columns = new ArrayList<>();
        Matcher idField = Pattern.compile("@TableId\\s*\\(([^)]*)\\)").matcher(entitySource);
        while (idField.find()) {
            String args = idField.group(1);
            Matcher quoted = Pattern.compile("\"([^\"]+)\"").matcher(args);
            columns.add(quoted.find() ? quoted.group(1) : "id");
        }
        Matcher tableField = Pattern.compile("@TableField\\s*\\(\\s*(?:value\\s*=\\s*)?\"([^\"]+)\"\\s*[,)]")
                .matcher(entitySource);
        while (tableField.find()) {
            columns.add(tableField.group(1));
        }
        return columns;
    }

    /** V42 中指定表的建表 DDL 块（CREATE TABLE 行起，至 ENGINE= 行止） */
    private static String ddlBlock(String sql, String table) {
        int start = sql.indexOf("CREATE TABLE IF NOT EXISTS `" + table + "`");
        assertNotNull(start, "V42 缺少 " + table + " 的 CREATE TABLE IF NOT EXISTS");
        int end = sql.indexOf("ENGINE=", start);
        assertTrue(end > start, table + " 建表语句缺少 ENGINE 结尾");
        return sql.substring(start, end);
    }

    // ===== 1. 全库差集哨兵 =====

    @Test
    @DisplayName("C-8-全库: 实体表 × DDL 差集 ⊆ 死代码白名单（新实体忘建表即失败）")
    void entityTablesCoveredByDdlExceptDeadCandidates() throws IOException {
        Set<String> entityTables = scanEntityTableFiles().keySet();
        Set<String> ddlTables = scanDdlTables();

        List<String> missing = entityTables.stream()
                .filter(t -> !ddlTables.contains(t.toLowerCase(Locale.ROOT)))
                .sorted().toList();
        List<String> unexpected = missing.stream()
                .filter(t -> !DEAD_CODE_CANDIDATE_TABLES.contains(t))
                .toList();
        assertTrue(unexpected.isEmpty(),
                "以下实体表在任何 DDL 路径均无 CREATE TABLE 且不在死代码白名单（C-8 复发）: " + unexpected
                        + "；请新增守卫式基线迁移并同步 V42_BASELINE_TABLES/本白名单");

        List<String> stale = DEAD_CODE_CANDIDATE_TABLES.stream()
                .filter(t -> !missing.contains(t))
                .toList();
        assertTrue(stale.isEmpty(),
                "死代码白名单条目已不再是差集（表已建或实体已删）: " + stale + "；请移出白名单保持最小集合");
    }

    @Test
    @DisplayName("C-8-白名单: 条目仍对应真实实体（实体删除断链即失败）")
    void deadCandidateTablesStillHaveEntities() throws IOException {
        Set<String> entityTables = scanEntityTableFiles().keySet();
        List<String> dangling = DEAD_CODE_CANDIDATE_TABLES.stream()
                .filter(t -> !entityTables.contains(t))
                .toList();
        assertTrue(dangling.isEmpty(), "白名单中的表已无对应 @TableName 实体: " + dangling);
    }

    // ===== 2. V42 覆盖断言 =====

    @Test
    @DisplayName("V42-覆盖: 恰好 26 张基线表，全部 IF NOT EXISTS 幂等且含主键")
    void v42CoversExactlyBaselineTables() {
        Matcher created = Pattern.compile("(?i)CREATE\\s+TABLE\\s+IF\\s+NOT\\s+EXISTS\\s+`([A-Za-z0-9_]+)`")
                .matcher(v42);
        Set<String> createdTables = new HashSet<>();
        while (created.find()) {
            createdTables.add(created.group(1));
        }
        assertEquals(V42_BASELINE_TABLES.size(), createdTables.size(),
                "V42 建表数量应恰为 " + V42_BASELINE_TABLES.size() + "，实际: " + createdTables);
        for (String table : V42_BASELINE_TABLES) {
            assertTrue(createdTables.contains(table), "V42 缺少基线表: " + table);
            assertTrue(Pattern.compile("(?i)PRIMARY\\s+KEY").matcher(ddlBlock(v42, table)).find(),
                    table + " 建表语句缺少 PRIMARY KEY");
        }

        // 不允许任何不带 IF NOT EXISTS 的裸 CREATE TABLE（幂等口径；行首锚定避开头注文字）
        Matcher bare = Pattern.compile("(?im)^\\s*CREATE\\s+TABLE(?!\\s+IF\\s+NOT\\s+EXISTS)").matcher(v42);
        assertFalse(bare.find(), "V42 必须全部使用 CREATE TABLE IF NOT EXISTS（幂等基线风格）");

        // 不触碰既有表/死代码表（基线只建本次差集表）
        for (String table : createdTables) {
            assertTrue(V42_BASELINE_TABLES.contains(table), "V42 建了清单之外的表: " + table);
        }
    }

    // ===== 3. 逐实体列核对 =====

    @Test
    @DisplayName("V42-列核对: 每张基线表包含对应实体全部 @TableId/@TableField 列")
    void v42TablesContainEveryEntityColumn() throws IOException {
        Map<String, Path> tableFiles = scanEntityTableFiles();
        for (String table : V42_BASELINE_TABLES) {
            Path entityFile = tableFiles.get(table);
            assertNotNull(entityFile, "V42 基线表 " + table + " 找不到对应 @TableName 实体");
            String entitySource = Files.readString(entityFile, StandardCharsets.UTF_8);
            List<String> columns = extractEntityColumns(entitySource);
            String block = ddlBlock(v42, table);
            for (String column : columns) {
                // Fields introduced after the V42 baseline are verified by their own migration.
                if (table.equals("bbs_second_hand_chat") && column.equals("offerState")) {
                    continue;
                }
                if (table.equals("bbs_clock_in_activity") && column.equals("deleted")) {
                    continue;
                }
                assertTrue(block.contains("`" + column + "`"),
                        table + " DDL 缺少实体声明列 `" + column + "`（实体 " + entityFile.getFileName()
                                + " 加字段必须同步 V42）");
            }
        }
    }

    @Test
    @DisplayName("V45: secondhand offer processing state is declared by the follow-up migration")
    void v45AddsOfferStateColumn() {
        assertTrue(v45.contains("ADD COLUMN `offerState`"),
                "V45 must add the persisted offer processing state column");
    }

    @Test
    @DisplayName("V60: clock-in activity soft-delete column is declared by the follow-up migration")
    void v60AddsClockInSoftDeleteColumn() {
        assertTrue(v60.contains("ADD COLUMN `deleted`"),
                "V60 must add the soft-delete column for bbs_clock_in_activity");
    }

    // ===== 4. 回滚与头注 =====

    @Test
    @DisplayName("U42-回滚: 基线表保留不自动 DROP（U38 先例），无可执行 DDL")
    void u42KeepsBaselineTables() {
        String effective = u42.replaceAll("(?m)^\\s*--.*$", ""); // 去除注释行后校验可执行语句
        assertFalse(effective.contains("DROP TABLE"), "基线表不得自动 DROP（可能已承载数据，对齐 U38 先例）");
        assertFalse(effective.contains("ALTER TABLE"), "U42 不应包含 DDL（纯注释说明 + 无害 SELECT）");
        assertFalse(effective.contains("ADD COLUMN"), "回滚脚本不应新增列");
        assertTrue(u42.contains("保留") && u42.contains("人工"), "U42 须说明基线表保留、人工处理原则");
    }

    @Test
    @DisplayName("V42/U42-头注: 当前编号无残留、回滚引用指向 U42")
    void headers_useCurrentVersionNumbers() {
        assertTrue(Pattern.compile("(?m)^-- V42:").matcher(v42).find(), "V42 头注须含行首当前编号标注");
        assertTrue(Pattern.compile("(?m)^-- U42:").matcher(u42).find(), "U42 头注须含行首当前编号标注");
        assertTrue(v42.contains("rollback/U42__rollback_entity_table_baseline.sql"),
                "V42 头注回滚引用须指向 U42");
        assertFalse(v42.contains("V43") || v42.contains("U43"), "V42 不得引用不存在的高版本号");
    }
}
