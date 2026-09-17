package com.feige.web.migration;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * V39: 抽奖核销码迁移 幂等性 + 实体列覆盖校验（v7-r1 审计 V7-R1-1 修复守卫）
 *
 * 无法在单测环境起 MySQL，按仓库既有迁移约定（V31/V32/V34/V37/V40 同款
 * information_schema 探测 + PREPARE/EXECUTE 幂等风格）做结构校验：
 * - V39 必须守卫补齐 LotteryParticipant 实体声明的全部 V13 未建列
 *   （V13 仅建 id/lottery_id/user_id/create_time；V3 的 deleted 补列带表存在性
 *   守卫、全新库上被跳过，故其余 11 列缺一即全新空库部署期 Unknown column 失败）
 * - 所有 ADD COLUMN 不带 AFTER 子句（消除列序依赖）
 * - (lottery_id, verify_code) 必须为唯一索引（撞码 DB 级兜底）
 * - U39 回滚必须覆盖且仅覆盖 V39 补齐的 11 列 + 索引，同样幂等
 * - 头注版本号不得残留改名前旧编号（V41/U41/U42）
 */
@DisplayName("V39 抽奖核销码迁移幂等性 + 实体列覆盖校验")
class V39LotteryVerifyCodeMigrationTest {

    private static String v39;
    private static String u39;

    /** LotteryParticipant 实体全部 @TableField 列（实体加字段必须同步维护此清单与本迁移） */
    private static final List<String> ENTITY_COLUMNS = List.of(
            "id", "lottery_id", "content_id", "user_id", "school_id", "is_winner",
            "prize_id", "prize_level", "prize_claimed", "participate_time",
            "win_time", "verify_code", "claimed_time", "deleted");

    /** V13 建表即有的列（V13:113-120 仅 4 列） */
    private static final List<String> V13_COLUMNS = List.of("id", "lottery_id", "user_id", "create_time");

    /** V39 必须补齐的列 = 实体声明列 - V13 已有列（create_time 为 DDL 专有，实体不映射） */
    private static List<String> v39RequiredColumns() {
        return ENTITY_COLUMNS.stream().filter(c -> !V13_COLUMNS.contains(c)).toList();
    }

    @BeforeAll
    static void loadMigrations() throws Exception {
        v39 = readResource("/db/migration/V39__lottery_prize_verify_code.sql");
        u39 = readResource("/db/migration/rollback/U39__rollback_lottery_prize_verify_code.sql");
    }

    private static String readResource(String path) throws Exception {
        try (InputStream in = V39LotteryVerifyCodeMigrationTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "迁移文件缺失: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** 指定列的 information_schema 守卫出现次数 */
    private static int countColumnGuards(String sql, String column) {
        Pattern p = Pattern.compile("COLUMN_NAME\\s*=\\s*'" + Pattern.quote(column) + "'");
        Matcher m = p.matcher(sql);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    private static int countIndexGuards(String sql, String indexName) {
        Pattern p = Pattern.compile("INDEX_NAME\\s*=\\s*'" + Pattern.quote(indexName) + "'");
        Matcher m = p.matcher(sql);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    @Test
    @DisplayName("V39-守卫补齐实体声明且 V13 未建的全部 11 列（全新空库不缺列）")
    void v39_addsEveryEntityColumnMissingFromV13() {
        List<String> required = v39RequiredColumns();
        assertEquals(11, required.size(), "实体列与 V13 基线差集应为 11 列，实体加字段请同步本测试与迁移");
        for (String column : required) {
            assertEquals(1, countColumnGuards(v39, column),
                    column + " 应恰好有一个 information_schema 列守卫");
            assertTrue(v39.contains("ADD COLUMN `" + column + "`"),
                    column + " 必须有守卫内的 ADD COLUMN（全新空库 V13 仅建 4 列）");
        }
    }

    @Test
    @DisplayName("V39-所有 ADD COLUMN 不带 AFTER 子句（不依赖列序，守卫跳过场景不受影响）")
    void v39_addsHaveNoAfterClause() {
        assertFalse(Pattern.compile("(?i)ADD\\s+COLUMN[^;]*\\bAFTER\\b").matcher(v39).find(),
                "ADD COLUMN 不得引用 AFTER 锚点列——全新空库上锚点列可能不存在（V7-R1-1 根因）");
    }

    @Test
    @DisplayName("V39-(lottery_id, verify_code) 为守卫式唯一索引，旧非唯一索引先删")
    void v39_verifyCodeIndexIsUnique() {
        assertTrue(v39.contains("ADD UNIQUE KEY `uk_lottery_participant_verify_code` (`lottery_id`, `verify_code`)"),
                "核销码索引必须为 (lottery_id, verify_code) 唯一索引（撞码 DB 级兜底，V7-R1-7 加固）");
        assertEquals(1, countIndexGuards(v39, "uk_lottery_participant_verify_code"),
                "唯一索引应有恰好一个存在性守卫（可重复执行）");
        assertTrue(v39.contains("DROP INDEX `idx_lottery_participant_verify_code`"),
                "旧版 V39 的非唯一索引须守卫删除，避免遗留双索引");
    }

    @Test
    @DisplayName("U39-回滚覆盖且仅覆盖 V39 全部 11 列 + 索引，幂等 DROP")
    void u39_rollbackCoversExactlyV39Columns() {
        for (String column : v39RequiredColumns()) {
            assertEquals(1, countColumnGuards(u39, column),
                    column + " 回滚应恰好有一个列存在性守卫");
            assertTrue(u39.contains("DROP COLUMN `" + column + "`"),
                    column + " 必须有守卫内的 DROP COLUMN");
        }
        assertEquals(1, countIndexGuards(u39, "uk_lottery_participant_verify_code"));
        assertEquals(1, countIndexGuards(u39, "idx_lottery_participant_verify_code"));
        assertFalse(u39.contains("ADD COLUMN"), "回滚脚本不应新增列");
    }

    @Test
    @DisplayName("U39-DROP 必须以列/索引存在为前提（存在才 DROP）")
    void u39_dropGuarded() {
        assertTrue(u39.contains("IF(@col_exists > 0"), "列 DROP 必须以列存在为前提");
        assertTrue(u39.contains("IF(@idx_exists > 0"), "索引 DROP 必须以索引存在为前提");
    }

    @Test
    @DisplayName("V39/U39-头注与引用无改名前旧编号残留（V41/U41/U42）")
    void headers_useCurrentVersionNumbers() {
        assertFalse(v39.contains("V42") || v39.contains("U42"), "V39 不得残留 V42/U42 编号");
        assertFalse(v39.contains("V41") || v39.contains("U41"),
                "V39 头注不得残留改名前的 V41/U41 编号（V41 现为模板库迁移）");
        assertFalse(u39.contains("U42") || u39.contains("V42"), "U39 不得残留 U42/V42 编号");
        assertFalse(u39.contains("U41") || u39.contains("V41"),
                "U39 头注不得残留改名前的 U41/V41 编号（V41 现为模板库迁移）");
        assertTrue(Pattern.compile("(?m)^-- V39:").matcher(v39).find(),
                "V39 头注须含行首当前编号标注");
        assertTrue(Pattern.compile("(?m)^-- U39:").matcher(u39).find(),
                "U39 头注须含行首当前编号标注");
        assertTrue(v39.contains("rollback/U39__rollback_lottery_prize_verify_code.sql"),
                "V39 头注回滚引用须指向 U39");
    }
}
