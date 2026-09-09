-- ============================================
-- V8: 修复 Secondhand 表名不匹配 + 补充缺失列
-- 创建时间: 2026-07-17
--
-- 【V38 前置于修复历史语法，已有环境需 flyway:repair 重算 checksum】
-- 原文件使用 MariaDB 专属的 `ADD COLUMN IF NOT EXISTS` / `CREATE INDEX IF NOT EXISTS`
-- 语法，MySQL 8.4 不支持，全新安装 Flyway 必失败。现原地改写为项目 V32~V37 的
-- information_schema 探测 + PREPARE/EXECUTE 幂等风格（语义不变）。
-- bbs_second_hand_order 由 V1 基线保证存在。
-- ============================================

-- V3 误将 deleted 列加到 bbs_secondhand，实际实体表名为 bbs_second_hand_order
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_second_hand_order` ADD COLUMN `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
    'SELECT ''bbs_second_hand_order.deleted already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND INDEX_NAME = 'idx_secondhand_order_deleted');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_second_hand_order` ADD INDEX `idx_secondhand_order_deleted` (`deleted`)',
    'SELECT ''idx_secondhand_order_deleted already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
