-- U4: 回滚 V4__security_fixes_and_new_tables.sql
-- 回滚: 移除新增表和索引
-- 【v6-r1 修复（V6-R1-2, P1）前置于本文件】原 `DROP INDEX IF EXISTS ... ON ...` 为
-- MariaDB 专属语法，MySQL 8.4 不支持；索引回滚改写为 information_schema 探测 +
-- PREPARE/EXECUTE 幂等守卫（对齐 U38）；`DROP TABLE IF EXISTS` 为 MySQL 支持语法，保留。

DROP TABLE IF EXISTS `bbs_hot_post_user`;
DROP TABLE IF EXISTS `bbs_hot_post_library`;

-- uk_bbsconfig_key（V4 唯一索引；重复数据退化时为普通索引 idx_bbsconfig_key，两个名字都尝试）
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_bbsconfig' AND INDEX_NAME = 'uk_bbsconfig_key');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_bbsconfig` DROP INDEX `uk_bbsconfig_key`',
    'SELECT ''uk_bbsconfig_key not found, try idx_bbsconfig_key'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_bbsconfig' AND INDEX_NAME = 'idx_bbsconfig_key');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_bbsconfig` DROP INDEX `idx_bbsconfig_key`',
    'SELECT ''idx_bbsconfig_key not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

DROP TABLE IF EXISTS `bbs_examine_question`;
DROP TABLE IF EXISTS `bbs_exchange_record`;
DROP TABLE IF EXISTS `bbs_exchange_item`;
DROP TABLE IF EXISTS `bbs_subscription_log`;

-- uk_lottery_participant（表若已先被 U13 删除，守卫 COUNT=0 自然跳过）
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND INDEX_NAME = 'uk_lottery_participant');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP INDEX `uk_lottery_participant`',
    'SELECT ''uk_lottery_participant not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
