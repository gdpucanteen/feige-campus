package com.feige.service;

import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableFieldInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.feige.service.domain.operation.entity.PageBuilderTemplate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PageBuilderTemplate 实体列映射校验（v7-r1 审计 V7-R1-2 修复守卫）
 *
 * schema 字段必须映射到 schema_json 列：SCHEMA 为 MySQL 保留字，
 * MyBatis-Plus 生成的 SELECT/INSERT/UPDATE 若含裸 schema 列将报 1064。
 * 直接断言 MP TableInfo 的运行期列名，确保生成的 SQL 与 V41 迁移 DDL 一致。
 */
@DisplayName("PageBuilderTemplate 实体 schema_json 列映射")
class PageBuilderTemplateColumnMappingTest extends MybatisPlusTestBase {

    @Test
    @DisplayName("schema 属性映射到 schema_json 列（非保留字裸列）")
    void schemaFieldMapsToSchemaJsonColumn() {
        TableInfo tableInfo = TableInfoHelper.getTableInfo(PageBuilderTemplate.class);
        assertNotNull(tableInfo, "MybatisPlusTestBase 应已初始化 PageBuilderTemplate 的 TableInfo 缓存");

        TableFieldInfo schemaField = tableInfo.getFieldList().stream()
                .filter(f -> "schema".equals(f.getProperty()))
                .findFirst()
                .orElse(null);
        assertNotNull(schemaField, "实体应有 schema 属性（API/Service 契约保持不变）");
        assertEquals("schema_json", schemaField.getColumn(),
                "schema 属性必须经 @TableField 映射到 schema_json 列（MySQL 保留字规避）");
    }

    @Test
    @DisplayName("逻辑删除列 deleted 正常映射（模板删除走 @TableLogic）")
    void deletedFieldMapped() {
        TableInfo tableInfo = TableInfoHelper.getTableInfo(PageBuilderTemplate.class);
        assertNotNull(tableInfo);
        assertTrue(tableInfo.isWithLogicDelete(), "deleted 应配置为逻辑删除字段");
        assertTrue(tableInfo.getFieldList().stream()
                        .anyMatch(f -> "schema_json".equals(f.getColumn())),
                "字段清单中应含 schema_json 列");
    }
}
