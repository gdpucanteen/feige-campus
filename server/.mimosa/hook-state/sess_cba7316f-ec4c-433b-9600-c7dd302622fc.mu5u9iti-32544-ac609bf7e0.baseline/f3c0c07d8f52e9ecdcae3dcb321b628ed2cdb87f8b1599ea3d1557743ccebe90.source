package com.feige.web.migration;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * V40: 跑腿取送凭证迁移 幂等性静态校验
 *
 * 无法在单测环境起 MySQL，按仓库既有迁移约定（V31/V32/V34/V37 同款
 * information_schema 探测 + PREPARE/EXECUTE 幂等风格）做结构校验：
 * - V40 每个补列都必须有 information_schema 守卫 + 守卫内动态 SQL 的 ADD COLUMN
 * - 列类型必须 VARCHAR(512)（与实体/DTO 校验长度一致）
 * - U40 回滚必须覆盖且仅覆盖 V40 新增的两列，同样幂等
 */
@DisplayName("V40 跑腿凭证迁移幂等性校验")
class V40ErrandEvidenceMigrationTest {

    private static String v40;
    private static String u40;

    @BeforeAll
    static void loadMigrations() throws Exception {
        v40 = readResource("/db/migration/V40__errand_evidence_photos.sql");
        u40 = readResource("/db/migration/rollback/U40__rollback_errand_evidence_photos.sql");
    }

    private static String readResource(String path) throws Exception {
        try (InputStream in = V40ErrandEvidenceMigrationTest.class.getResourceAsStream(path)) {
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

    private static int countPreparedBlocks(String sql) {
        Pattern p = Pattern.compile("PREPARE stmt FROM @sql;");
        Matcher m = p.matcher(sql);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    @Test
    @DisplayName("V40-两列均为 VARCHAR(512)，与实体/DTO 长度校验一致")
    void v40_columnsAreVarchar512() {
        assertTrue(v40.contains("ADD COLUMN `pickup_photo_url` VARCHAR(512)"),
                "pickup_photo_url 必须 VARCHAR(512)");
        assertTrue(v40.contains("ADD COLUMN `deliver_photo_url` VARCHAR(512)"),
                "deliver_photo_url 必须 VARCHAR(512)");
    }

    @Test
    @DisplayName("V40-每个补列都有 information_schema 守卫（可重复执行）")
    void v40_idempotentGuards() {
        assertEquals(1, countColumnGuards(v40, "pickup_photo_url"),
                "pickup_photo_url 应恰好有一个 information_schema 守卫");
        assertEquals(1, countColumnGuards(v40, "deliver_photo_url"),
                "deliver_photo_url 应恰好有一个 information_schema 守卫");
        assertEquals(2, countPreparedBlocks(v40), "应有两个 PREPARE/EXECUTE 幂等执行块");
    }

    @Test
    @DisplayName("U40-回滚覆盖且仅覆盖 V40 两列，幂等 DROP")
    void u40_rollbackCoversExactlyBothColumns() {
        assertEquals(1, countColumnGuards(u40, "pickup_photo_url"));
        assertEquals(1, countColumnGuards(u40, "deliver_photo_url"));
        assertTrue(u40.contains("DROP COLUMN `pickup_photo_url`"));
        assertTrue(u40.contains("DROP COLUMN `deliver_photo_url`"));
        assertFalse(u40.contains("ADD COLUMN"), "回滚脚本不应新增列");
        assertEquals(2, countPreparedBlocks(u40), "回滚应有两个幂等执行块");
    }

    @Test
    @DisplayName("U40-回滚列守卫不得误删未存在列（存在才 DROP）")
    void u40_dropGuarded() {
        // V37 风格: @sql = IF(@col_exists > 0, DROP, skip)
        assertTrue(u40.contains("IF(@col_exists > 0"), "DROP 必须以列存在为前提");
    }

    @Test
    @DisplayName("V40-双向评价无需 DDL: 不得对 bbs_errand_rating 执行 DDL（对称列 V16 已建）")
    void v40_doesNotTouchRatingTable() {
        // 禁止的是 DDL 语句（注释中的说明性提及不算）
        Matcher ddl = Pattern.compile(
                "(?i)(ALTER\\s+TABLE|CREATE\\s+TABLE|DROP\\s+TABLE)[^;]*bbs_errand_rating").matcher(v40);
        assertFalse(ddl.find(), "双向评价复用 bbs_errand_rating 对称设计，V40 不应有该表的 DDL");
    }
}
