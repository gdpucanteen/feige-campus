-- U5: 回滚 V5__service_layer_race_condition_fixes.sql
-- 回滚: 移除关注唯一约束、报名人数字段
-- 【v6-r1 修复（V6-R1-2, P1）前置于本文件】原 `DROP INDEX IF EXISTS ... ON ...` /
-- `DROP COLUMN IF EXISTS` 为 MariaDB 专属语法，MySQL 8.4 不支持；现改写为
-- information_schema 探测 + PREPARE/EXECUTE 幂等守卫（对齐 U38）。

-- uk_focus_uid_tid
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_focus' AND INDEX_NAME = 'uk_focus_uid_tid');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_focus` DROP INDEX `uk_focus_uid_tid`',
    'SELECT ''uk_focus_uid_tid not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- sign_up_activity.current_count
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sign_up_activity' AND COLUMN_NAME = 'current_count');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `sign_up_activity` DROP COLUMN `current_count`',
    'SELECT ''sign_up_activity.current_count not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
