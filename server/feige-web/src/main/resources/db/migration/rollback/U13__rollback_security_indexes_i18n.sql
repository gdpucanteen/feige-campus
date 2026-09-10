-- U13: 回滚 V13__security_indexes_new_tables_i18n.sql
-- 回滚: 移除 openId 唯一索引、phoneHash 字段、School appSecret 字段、新业务表、i18n 字段
-- 【v6-r1 修复（V6-R1-2, P1）前置于本文件】原 `DROP COLUMN IF EXISTS` /
-- `DROP INDEX IF EXISTS ... ON ...` 为 MariaDB 专属语法，MySQL 8.4 不支持；现改写为
-- information_schema 探测 + PREPARE/EXECUTE 幂等守卫（对齐 U38）；
-- `DROP TABLE IF EXISTS` 为 MySQL 支持语法，保留。

-- 移除 i18n 多语言字段
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_exchange_item' AND COLUMN_NAME = 'name_ja');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_exchange_item` DROP COLUMN `name_ja`',
    'SELECT ''bbs_exchange_item.name_ja not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_exchange_item' AND COLUMN_NAME = 'name_zh_tw');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_exchange_item` DROP COLUMN `name_zh_tw`',
    'SELECT ''bbs_exchange_item.name_zh_tw not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_exchange_item' AND COLUMN_NAME = 'name_en');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_exchange_item` DROP COLUMN `name_en`',
    'SELECT ''bbs_exchange_item.name_en not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_plate' AND COLUMN_NAME = 'plate_name_ja');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_plate` DROP COLUMN `plate_name_ja`',
    'SELECT ''bbs_plate.plate_name_ja not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_plate' AND COLUMN_NAME = 'plate_name_zh_tw');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_plate` DROP COLUMN `plate_name_zh_tw`',
    'SELECT ''bbs_plate.plate_name_zh_tw not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_plate' AND COLUMN_NAME = 'plate_name_en');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_plate` DROP COLUMN `plate_name_en`',
    'SELECT ''bbs_plate.plate_name_en not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_school' AND COLUMN_NAME = 'school_name_ja');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_school` DROP COLUMN `school_name_ja`',
    'SELECT ''bbs_school.school_name_ja not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_school' AND COLUMN_NAME = 'school_name_zh_tw');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_school` DROP COLUMN `school_name_zh_tw`',
    'SELECT ''bbs_school.school_name_zh_tw not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_school' AND COLUMN_NAME = 'school_name_en');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_school` DROP COLUMN `school_name_en`',
    'SELECT ''bbs_school.school_name_en not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 删除新业务表（MySQL 支持的幂等写法，保留）
DROP TABLE IF EXISTS `bbs_party_join`;
DROP TABLE IF EXISTS `bbs_party`;
DROP TABLE IF EXISTS `bbs_seven_day_couple`;
DROP TABLE IF EXISTS `bbs_blind_box`;
DROP TABLE IF EXISTS `bbs_lottery_participant`;
DROP TABLE IF EXISTS `bbs_lottery`;
DROP TABLE IF EXISTS `bbs_clock_in`;

-- 移除 School appSecret 字段
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_school' AND COLUMN_NAME = 'appSecret');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_school` DROP COLUMN `appSecret`',
    'SELECT ''bbs_school.appSecret not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 移除 phoneHash 索引和字段
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND INDEX_NAME = 'idx_user_phone_hash');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_user` DROP INDEX `idx_user_phone_hash`',
    'SELECT ''idx_user_phone_hash not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'phoneHash');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_user` DROP COLUMN `phoneHash`',
    'SELECT ''bbs_user.phoneHash not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 移除 openId 唯一索引
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND INDEX_NAME = 'uk_user_openid');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_user` DROP INDEX `uk_user_openid`',
    'SELECT ''uk_user_openid not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
