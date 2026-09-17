package com.feige.web.migration;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * V50: DIMC-06 评价域唯一索引迁移 幂等性 + 结构校验
 *
 * （docs/operations/KNOWN-ISSUES-AND-OPS.md DIMC-06 / audit-findings/dim-consistency.md D-1/D-2）
 *
 * 无法在单测环境起 MySQL，按仓库既有迁移约定（V31/V32/V34/V37~V46 同款
 * information_schema 探测 + PREPARE/EXECUTE 幂等风格）做结构校验：
 * - 两张表必须先自联去重（保留 update_time 最新/id 最大一行，V30 同款）再加唯一索引，
 *   否则存量重复行会让 ADD UNIQUE 直接失败
 * - bbs_ratinglike 必须有守卫式 UNIQUE(rating_id, user_id)（并发双击双行 + like_count 双计根治），
 *   被其前缀覆盖的旧普通索引 idx_rating_user 必须守卫删除
 * - bbs_user_rating 必须有守卫式 UNIQUE(object_id, user_id)（rate() 唯一约束兜底 Bug#48 生效前提；
 *   该表无删评重评入口，deleted 不参与唯一键）
 * - like_count 必须按事实源（bbs_ratinglike 中 is_dislike=0 行数）一次性对账且带"不一致才更新"守卫
 * - U50 回滚必须幂等：删两个唯一索引 + 守卫恢复 idx_rating_user，不得含 ADD UNIQUE/DROP COLUMN
 */
@DisplayName("V50 评价域唯一索引迁移幂等性 + 结构校验")
class V50RatingUniquenessMigrationTest {

    private static String v50;
    private static String u50;

    @BeforeAll
    static void loadMigrations() throws Exception {
        v50 = readResource("/db/migration/V50__rating_uniqueness_guards.sql");
        u50 = readResource("/db/migration/rollback/U50__rollback_rating_uniqueness_guards.sql");
    }

    private static String readResource(String path) throws Exception {
        try (InputStream in = V50RatingUniquenessMigrationTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "迁移文件缺失: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static int countIndexGuards(String sql, String indexName) {
        Pattern p = Pattern.compile("INDEX_NAME\\s*=\\s*'" + Pattern.quote(indexName) + "'");
        java.util.regex.Matcher m = p.matcher(sql);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    @Test
    @DisplayName("V50-两张表先自联去重再加唯一索引（保留最新一行，V30 同款）")
    void v50_deduplicatesBeforeAddingUnique() {
        // bbs_ratinglike 与 bbs_user_rating 各一次 DELETE older 自联
        assertEquals(2, countOccurrences(v50, "DELETE older"),
                "必须对两张表各做一次存量重复行收敛（否则 ADD UNIQUE 在存量重复行上失败）");
        assertTrue(v50.contains("FROM `bbs_ratinglike` older"), "bbs_ratinglike 缺少去重自联");
        assertTrue(v50.contains("FROM `bbs_user_rating` older"), "bbs_user_rating 缺少去重自联");
        // 保留最新: update_time 优先、id 兜底（各表两处：join 条件共用一句）
        assertEquals(2, countOccurrences(v50, "newer.`update_time` > older.`update_time`"));
        assertEquals(2, countOccurrences(v50, "newer.`id` > older.`id`"), "update_time 并列时必须按 id 保留一行");
    }

    @Test
    @DisplayName("V50-bbs_ratinglike 守卫式唯一索引 (rating_id, user_id)，旧普通索引守卫删除")
    void v50_ratinglikeUniqueIndex() {
        assertTrue(v50.contains(
                        "ALTER TABLE `bbs_ratinglike` ADD UNIQUE KEY `uk_ratinglike_rating_user` (`rating_id`, `user_id`)"),
                "bbs_ratinglike 必须加 (rating_id, user_id) 唯一索引（DIMC-06/D-1 根治）");
        assertEquals(1, countIndexGuards(v50, "uk_ratinglike_rating_user"),
                "唯一索引应有恰好一个存在性守卫（可重复执行）");
        assertTrue(v50.contains("ALTER TABLE `bbs_ratinglike` DROP INDEX `idx_rating_user`"),
                "被唯一索引前缀覆盖的旧普通索引 idx_rating_user 必须删除");
        assertEquals(1, countIndexGuards(v50, "idx_rating_user"));
    }

    @Test
    @DisplayName("V50-bbs_user_rating 守卫式唯一索引 (object_id, user_id)")
    void v50_userRatingUniqueIndex() {
        assertTrue(v50.contains(
                        "ALTER TABLE `bbs_user_rating` ADD UNIQUE KEY `uk_user_rating_object_user` (`object_id`, `user_id`)"),
                "bbs_user_rating 必须加 (object_id, user_id) 唯一索引（Bug#48 兜底生效前提）");
        assertEquals(1, countIndexGuards(v50, "uk_user_rating_object_user"),
                "唯一索引应有恰好一个存在性守卫（可重复执行）");
        // 该表无删评重评入口，deleted 不参与唯一键；若未来开放需同步改迁移与实体（KNOWN-ISSUES 备注）
        assertFalse(v50.contains("`object_id`, `user_id`, `deleted`"),
                "唯一键不得包含 deleted（当前无删评重评入口，见 V50 头注）");
    }

    @Test
    @DisplayName("V50-like_count 按事实源对账且仅更新不一致行（A-4 历史双计修复）")
    void v50_likeCountReconcile() {
        assertTrue(v50.contains("SUM(`is_dislike` = 0)"), "事实源口径 = bbs_ratinglike 中点赞行数");
        assertTrue(v50.contains("SET ur.`like_count` = COALESCE(t.like_cnt, 0)"));
        assertTrue(v50.contains("WHERE ur.`like_count` <> COALESCE(t.like_cnt, 0)"),
                "必须带不一致守卫（重复执行零副作用）");
    }

    @Test
    @DisplayName("V50-全部 DDL 走 PREPARE/EXECUTE 且不带 AFTER 子句")
    void v50_guardsUsePrepareExecute() {
        assertFalse(Pattern.compile("(?i)ADD\\s+COLUMN[^;]*\\bAFTER\\b").matcher(v50).find(),
                "V50 不涉及补列，任何 ADD COLUMN/AFTER 均属多余");
        long prepareCount = countOccurrences(v50, "PREPARE stmt FROM @sql;");
        long executeCount = countOccurrences(v50, "EXECUTE stmt;");
        assertEquals(prepareCount, executeCount, "每个 PREPARE 必须配对 EXECUTE");
        assertEquals(3, prepareCount, "三条守卫式 DDL（两个唯一索引 + 一个旧索引删除）");
    }

    @Test
    @DisplayName("U50-回滚幂等删除两个唯一索引并恢复 idx_rating_user，不做结构外变更")
    void u50_rollbackCoversExactlyV50Indexes() {
        assertEquals(1, countIndexGuards(u50, "uk_ratinglike_rating_user"));
        assertEquals(1, countIndexGuards(u50, "uk_user_rating_object_user"));
        assertTrue(u50.contains("ALTER TABLE `bbs_ratinglike` DROP INDEX `uk_ratinglike_rating_user`"));
        assertTrue(u50.contains("ALTER TABLE `bbs_user_rating` DROP INDEX `uk_user_rating_object_user`"));
        // 恢复 V42 基线普通索引（守卫式，幂等）
        assertTrue(u50.contains(
                        "ALTER TABLE `bbs_ratinglike` ADD KEY `idx_rating_user` (`rating_id`, `user_id`)"),
                "回滚必须恢复 V42 基线的 idx_rating_user 普通索引");
        assertEquals(1, countIndexGuards(u50, "idx_rating_user"));
        assertFalse(u50.contains("ADD UNIQUE"), "回滚脚本不得新增唯一索引");
        assertFalse(u50.contains("DROP COLUMN"), "回滚脚本不得删列");
        assertFalse(u50.contains("DELETE "), "回滚脚本不得做数据清理（数据修复不可逆，见头注）");
    }

    @Test
    @DisplayName("V50/U50-头注编号与回滚引用规范")
    void headers_useCurrentVersionNumbers() {
        assertTrue(Pattern.compile("(?m)^-- V50:").matcher(v50).find(), "V50 头注须含行首当前编号标注");
        assertTrue(Pattern.compile("(?m)^-- U50:").matcher(u50).find(), "U50 头注须含行首当前编号标注");
        assertTrue(v50.contains("rollback/U50__rollback_rating_uniqueness_guards.sql"),
                "V50 头注回滚引用须指向 U50");
        assertFalse(v50.contains("V51") || v50.contains("U51"), "V50 不得引用未来版本号");
    }

    private static int countOccurrences(String text, String needle) {
        int n = 0;
        int idx = 0;
        while ((idx = text.indexOf(needle, idx)) >= 0) {
            n++;
            idx += needle.length();
        }
        return n;
    }
}
