-- =====================================================
-- U32: 回滚 V32__r02_r03_r06_r07_ddl_followups.sql
-- 仅回滚本次迁移新增的列/索引/表，不删除兜底创建的既有业务表
-- 【v6-r1 修复（V6-R1-2, P1）前置于本文件】原 `DROP COLUMN IF EXISTS` /
-- `DROP INDEX IF EXISTS` 为 MariaDB 专属语法，MySQL 8.4 不支持；现改写为
-- information_schema 探测 + PREPARE/EXECUTE 幂等守卫（对齐 U38）；
-- `DROP TABLE IF EXISTS` 为 MySQL 支持语法，保留。
-- =====================================================

-- ① bbs_announcement.imageUrl
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_announcement' AND COLUMN_NAME = 'imageUrl');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_announcement` DROP COLUMN `imageUrl`',
    'SELECT ''bbs_announcement.imageUrl not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ② 索引（唯一/退化普通索引都尝试移除，幂等）
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_reward' AND INDEX_NAME = 'uk_reward_content');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_reward` DROP INDEX `uk_reward_content`',
    'SELECT ''uk_reward_content not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_reward' AND INDEX_NAME = 'idx_reward_content');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_reward` DROP INDEX `idx_reward_content`',
    'SELECT ''idx_reward_content not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_signupinfo' AND INDEX_NAME = 'uk_signupinfo_activity_user');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_signupinfo` DROP INDEX `uk_signupinfo_activity_user`',
    'SELECT ''uk_signupinfo_activity_user not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_signupinfo' AND INDEX_NAME = 'idx_signupinfo_activity_user');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_signupinfo` DROP INDEX `idx_signupinfo_activity_user`',
    'SELECT ''idx_signupinfo_activity_user not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_hot_post_user' AND INDEX_NAME = 'uk_hot_post_user_content');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_hot_post_user` DROP INDEX `uk_hot_post_user_content`',
    'SELECT ''uk_hot_post_user_content not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_hot_post_user' AND INDEX_NAME = 'idx_hot_post_user_content');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_hot_post_user` DROP INDEX `idx_hot_post_user_content`',
    'SELECT ''idx_hot_post_user_content not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ④ bbs_userplate（V32 新表；若为存量遗留表则说明 V32 未创建它，DROP IF EXISTS 幂等）
DROP TABLE IF EXISTS `bbs_userplate`;
