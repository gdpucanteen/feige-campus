-- U31: 回滚 V31__seven_day_matching_schema.sql
-- 回滚: 删除七日匹配两张新表，情侣表退回 V31 前形态（移除拆分列/索引，恢复 uk_seven_day_user）
-- 【v6-r1 修复（V6-R1-2, P1）前置于本文件】原多子句 ALTER 中混用 MariaDB 专属的
-- `DROP COLUMN IF EXISTS`，MySQL 8.4 不支持；现逐项改写为 information_schema 探测 +
-- PREPARE/EXECUTE 幂等守卫（对齐 U38）；`DROP TABLE IF EXISTS` 为 MySQL 支持语法，保留。
-- 注意: 恢复 uk_seven_day_user 前请确认无重复 user_id 数据（V31 曾做折叠）。

DROP TABLE IF EXISTS `bbs_seven_day_square`;
DROP TABLE IF EXISTS `bbs_seven_day_person`;

-- 移除 V31 拆分出的三个索引
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND INDEX_NAME = 'uk_seven_day_couple_pair');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_seven_day_couple` DROP INDEX `uk_seven_day_couple_pair`',
    'SELECT ''uk_seven_day_couple_pair not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND INDEX_NAME = 'idx_seven_day_couple_user');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_seven_day_couple` DROP INDEX `idx_seven_day_couple_user`',
    'SELECT ''idx_seven_day_couple_user not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND INDEX_NAME = 'idx_seven_day_couple_girl');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_seven_day_couple` DROP INDEX `idx_seven_day_couple_girl`',
    'SELECT ''idx_seven_day_couple_girl not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 恢复 V31 前的唯一约束 uk_seven_day_user(user_id)
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND INDEX_NAME = 'uk_seven_day_user');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_seven_day_couple` ADD UNIQUE KEY `uk_seven_day_user` (`user_id`)',
    'SELECT ''uk_seven_day_user already exists, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 移除 V31 拆分列
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND COLUMN_NAME = 'batch_num');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_seven_day_couple` DROP COLUMN `batch_num`',
    'SELECT ''bbs_seven_day_couple.batch_num not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND COLUMN_NAME = 'boy_user_id');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_seven_day_couple` DROP COLUMN `boy_user_id`',
    'SELECT ''bbs_seven_day_couple.boy_user_id not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND COLUMN_NAME = 'boy_nickname');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_seven_day_couple` DROP COLUMN `boy_nickname`',
    'SELECT ''bbs_seven_day_couple.boy_nickname not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND COLUMN_NAME = 'girl_user_id');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_seven_day_couple` DROP COLUMN `girl_user_id`',
    'SELECT ''bbs_seven_day_couple.girl_user_id not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND COLUMN_NAME = 'girl_nickname');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_seven_day_couple` DROP COLUMN `girl_nickname`',
    'SELECT ''bbs_seven_day_couple.girl_nickname not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND COLUMN_NAME = 'couple_name');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_seven_day_couple` DROP COLUMN `couple_name`',
    'SELECT ''bbs_seven_day_couple.couple_name not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND COLUMN_NAME = 'square_pair');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_seven_day_couple` DROP COLUMN `square_pair`',
    'SELECT ''bbs_seven_day_couple.square_pair not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
