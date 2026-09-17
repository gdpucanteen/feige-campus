package com.feige.web.migration;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * V41: 页面装修云端模板库迁移校验（v7-r1 审计 V7-R1-2 / V7-R1-4 修复守卫）
 *
 * - schema 列必须命名为 schema_json：SCHEMA 为 MySQL 8.0/8.4 保留字 (R)，
 *   MyBatis-Plus 3.5 默认不做关键字转义，裸 `schema` 列在实体生成的
 *   SELECT/INSERT/UPDATE 中报 1064（列名映射见 PageBuilderTemplateColumnMappingTest）
 * - V41/U41 头注不得残留改名前旧编号（V42/U42）
 */
@DisplayName("V41 云端模板库迁移校验（schema_json 保留字规避 + 版本号）")
class V41PageBuilderTemplateMigrationTest {

    private static String v41;
    private static String u41;

    @BeforeAll
    static void loadMigrations() throws Exception {
        v41 = readResource("/db/migration/V41__page_builder_template_library.sql");
        u41 = readResource("/db/migration/rollback/U41__rollback_page_builder_template_library.sql");
    }

    private static String readResource(String path) throws Exception {
        try (InputStream in = V41PageBuilderTemplateMigrationTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "迁移文件缺失: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    @DisplayName("V41-schema 列命名为 schema_json（MySQL 保留字规避）")
    void v41_schemaColumnNamedSchemaJson() {
        assertTrue(v41.contains("`schema_json` MEDIUMTEXT NOT NULL"),
                "模板 schema 列必须为 schema_json");
        assertFalse(v41.contains("`schema`"),
                "V41 不得出现裸 `schema` 列（保留字，MP 不转义运行期 1064）");
    }

    @Test
    @DisplayName("V41/U41-头注以当前编号开头，无 V42/U42 改名前残留")
    void headers_useCurrentVersionNumbers() {
        assertTrue(v41.trim().startsWith("-- V41:"), "V41 头注须以当前编号开头");
        assertTrue(u41.trim().startsWith("-- U41:"), "U41 头注须以当前编号开头");
        assertFalse(v41.contains("V42") || v41.contains("U42"), "V41 不得残留 V42/U42 编号");
        assertFalse(u41.contains("V42") || u41.contains("U42"), "U41 不得残留 V42/U42 编号");
    }

    @Test
    @DisplayName("U41-整表 DROP 且幂等")
    void u41_dropsTableIdempotently() {
        assertTrue(u41.contains("DROP TABLE IF EXISTS `bbs_page_builder_template`"));
    }
}
