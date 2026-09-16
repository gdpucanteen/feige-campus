package com.feige.web.migration;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * V55: V3-R1-6 平台超管显式标记迁移 幂等性 + 结构校验
 *
 * （docs/operations/KNOWN-ISSUES-AND-OPS.md 登记簿 V3-R1-6）
 *
 * 无法在单测环境起 MySQL，按仓库既有迁移约定（V38~V54 同款
 * information_schema 探测 + PREPARE/EXECUTE 幂等风格）做结构校验：
 * - bbs_user 必须守卫补列 isPlatformAdmin TINYINT NOT NULL DEFAULT 0
 *   （列名对齐本表 camelCase 惯例: userId/schoolId/userType，见 V1 baseline）
 * - 存量回填必须限定 管理员口径(userType>=3) + 平台哨兵(schoolId=0/NULL)，
 *   且带 isPlatformAdmin=0 状态守卫（重复执行零副作用）
 * - U55 回滚必须幂等守卫删列，不做数据清理（标记可由哨兵口径再生）
 */
@DisplayName("V55 平台超管显式标记迁移幂等性 + 结构校验")
class V55PlatformAdminMigrationTest {

    private static String v55;
    private static String u55;

    @BeforeAll
    static void loadMigrations() throws Exception {
        v55 = readResource("/db/migration/V55__platform_admin_flag.sql");
        u55 = readResource("/db/migration/rollback/U55__rollback_platform_admin_flag.sql");
    }

    private static String readResource(String path) throws Exception {
        try (InputStream in = V55PlatformAdminMigrationTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "迁移文件缺失: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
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

    @Test
    @DisplayName("V55-bbs_user 守卫补列 isPlatformAdmin TINYINT NOT NULL DEFAULT 0")
    void v55_addsPlatformAdminColumnWithGuard() {
        assertTrue(v55.contains(
                        "ALTER TABLE `bbs_user` ADD COLUMN `isPlatformAdmin` TINYINT NOT NULL DEFAULT 0"),
                "必须为 bbs_user 补 isPlatformAdmin 列（NOT NULL DEFAULT 0，存量行为默认非超管）");
        assertEquals(1, countOccurrences(v55,
                        "TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'isPlatformAdmin'"),
                "补列前必须有恰好一个 information_schema 存在性守卫（可重复执行）");
    }

    @Test
    @DisplayName("V55-存量回填限定管理员+平台哨兵口径且带状态守卫")
    void v55_backfillScopedToAdminSentinel() {
        assertTrue(v55.contains("UPDATE `bbs_user` SET `isPlatformAdmin` = 1"),
                "必须有存量回填 UPDATE");
        assertTrue(v55.contains("`userType` >= 3"),
                "回填必须限定管理员口径 userType>=3（与 AuthController 管理员门禁同口径）");
        assertTrue(v55.contains("`schoolId` = 0 OR `schoolId` IS NULL"),
                "回填必须限定平台哨兵 schoolId=0/NULL（原 isSuperAdmin 唯一判定来源）");
        assertTrue(v55.contains("AND `isPlatformAdmin` = 0"),
                "回填必须带 isPlatformAdmin=0 状态守卫（重复执行零副作用）");
    }

    @Test
    @DisplayName("V55-全部 DDL 走 PREPARE/EXECUTE 且配对完整")
    void v55_guardsUsePrepareExecute() {
        long prepareCount = countOccurrences(v55, "PREPARE stmt FROM @sql;");
        long executeCount = countOccurrences(v55, "EXECUTE stmt;");
        long deallocateCount = countOccurrences(v55, "DEALLOCATE PREPARE stmt;");
        assertEquals(1, prepareCount, "V55 仅一条守卫式 DDL（补列）");
        assertEquals(prepareCount, executeCount, "每个 PREPARE 必须配对 EXECUTE");
        assertEquals(prepareCount, deallocateCount, "每个 PREPARE 必须释放");
    }

    @Test
    @DisplayName("U55-回滚幂等守卫删列，不做结构外变更")
    void u55_rollbackDropsColumnGuarded() {
        assertTrue(u55.contains("ALTER TABLE `bbs_user` DROP COLUMN `isPlatformAdmin`"),
                "回滚必须守卫删除 isPlatformAdmin 列");
        assertEquals(1, countOccurrences(u55,
                        "TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'isPlatformAdmin'"),
                "删列前必须有恰好一个 information_schema 存在性守卫（可重复执行）");
        assertFalse(u55.contains("UPDATE "), "回滚不得做数据清理（标记可由哨兵口径再生，见头注）");
        assertFalse(u55.contains("ADD COLUMN"), "回滚不得新增列");
        assertFalse(u55.contains("DROP INDEX") || u55.contains("ADD INDEX"),
                "回滚不得触碰索引（V55 未建索引）");
    }

    @Test
    @DisplayName("V55/U55-头注编号与回滚引用规范")
    void headers_useCurrentVersionNumbers() {
        assertTrue(Pattern.compile("(?m)^-- V55:").matcher(v55).find(), "V55 头注须含行首当前编号标注");
        assertTrue(Pattern.compile("(?m)^-- U55:").matcher(u55).find(), "U55 头注须含行首当前编号标注");
        assertTrue(v55.contains("rollback/U55__rollback_platform_admin_flag.sql"),
                "V55 头注回滚引用须指向 U55");
        assertFalse(v55.contains("V56") || v55.contains("U56"), "V55 不得引用未来版本号");
        assertFalse(u55.contains("V56") || u55.contains("U56"), "U55 不得引用未来版本号");
    }
}
