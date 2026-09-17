-- U9: 回滚 V9__rider_balance_and_signup_deleted.sql
-- 回滚: 移除 signup 表 deleted 列、rider 余额相关字段
-- 注意: 请根据 V9 实际内容调整
-- 【v6-r1 修复（V6-R1-2, P1）前置于本文件】原 `DROP COLUMN IF EXISTS` 为 MariaDB
-- 专属语法，MySQL 8.4 不支持；现改写为 information_schema 探测 + PREPARE/EXECUTE
-- 幂等守卫（对齐 U38）。V9 的 rider 余额列由 V4 首创，回滚见 U4 语义（本脚本不动）。

-- bbs_signupinfo.deleted
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_signupinfo' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_signupinfo` DROP COLUMN `deleted`',
    'SELECT ''bbs_signupinfo.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
