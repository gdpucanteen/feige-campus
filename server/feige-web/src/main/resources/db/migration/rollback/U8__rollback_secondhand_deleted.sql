-- U8: 回滚 V8__fix_secondhand_table_deleted_column.sql
-- 回滚: 移除 bbs_second_hand_order.deleted 列和索引
-- 【v6-r1 修复（V6-R1-2, P1）前置于本文件】原 `DROP INDEX IF EXISTS ... ON ...` /
-- `DROP COLUMN IF EXISTS` 为 MariaDB 专属语法，MySQL 8.4 不支持；现改写为
-- information_schema 探测 + PREPARE/EXECUTE 幂等守卫（对齐 U38）。

-- idx_secondhand_order_deleted
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND INDEX_NAME = 'idx_secondhand_order_deleted');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_second_hand_order` DROP INDEX `idx_secondhand_order_deleted`',
    'SELECT ''idx_secondhand_order_deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_second_hand_order.deleted
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_second_hand_order` DROP COLUMN `deleted`',
    'SELECT ''bbs_second_hand_order.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
