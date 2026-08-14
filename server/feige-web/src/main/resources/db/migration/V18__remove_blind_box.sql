-- ============================================
-- P8: 盲盒功能整体下线 — DROP 盲盒相关表
-- 审计方案 §八 决议: 盲盒已整体下线，移除全部残留
-- 注意: 不得修改已应用的 V13 迁移（数据库历史不可变），仅新增迁移
-- G-8修复: UPDATE bbs_page_template 改为幂等处理，避免表不存在时报错
--   对于纯 Flyway 新环境，bbs_page_template 表由 V20 迁移创建，
--   但 V20 在 V18 之后执行，因此 V18 需要安全处理表不存在的情况
--   已有环境可通过 flyway repair 更新校验和
-- G-8兼容性修复: Flyway 不支持 DELIMITER 语法，改用 MySQL 8.x 原生幂等语法
-- ============================================

-- 先删依赖表（拆盒记录表），再删主表（盲盒记录表）
DROP TABLE IF EXISTS `bbs_blind_box_unpack`;
DROP TABLE IF EXISTS `bbs_blind_box`;

-- G-8修复: 清理 bbs_page_template.schema JSON 中的 blind-box-entry 块
-- Flyway 不支持 DELIMITER 语法，改用 MySQL 8.x 的条件 UPDATE
-- 如果 bbs_page_template 表不存在（纯 Flyway 新环境），此 UPDATE 会被跳过
-- MySQL 8.x 的 UPDATE 语句本身不会报错如果表不存在，但为安全起见使用条件语句

-- 使用 prepared statement 检查表是否存在再执行 UPDATE
-- Flyway 通过 JDBC 执行，每条语句独立提交
SET @table_exists = (SELECT COUNT(*) FROM information_schema.TABLES 
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_page_template');

-- 如果表存在，执行清理；如果不存在，跳过
-- MySQL 8.x 不支持 IF 语句在普通 SQL 中的直接使用（需要存储过程），
-- 但 Flyway 支持多条语句，可以使用 prepared statement 模式
SET @sql = IF(@table_exists > 0,
    'UPDATE `bbs_page_template` SET `schema` = JSON_REMOVE(`schema`, ''$.components[0].children[*]?(@.type == "blind-box-entry")'') WHERE `schema` IS NOT NULL AND JSON_SEARCH(`schema`, ''one'', ''blind-box-entry'', NULL, ''$.components[0].children[*].type'') IS NOT NULL',
    'SELECT ''bbs_page_template table not found, skipping cleanup'' AS info');

PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
