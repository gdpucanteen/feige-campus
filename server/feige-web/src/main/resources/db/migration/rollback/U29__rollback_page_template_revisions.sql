-- U29: 回滚 V29__page_template_revisions.sql
-- Manual rollback only. Export revision/outbox tables before executing this script.
-- 【v6-r1 修复（V6-R1-2, P1）前置于本文件】原 `DROP COLUMN IF EXISTS` 为 MariaDB
-- 专属语法，MySQL 8.4 不支持；现改写为 information_schema 探测 + PREPARE/EXECUTE
-- 幂等守卫（对齐 U38）；`DROP TABLE IF EXISTS` 为 MySQL 支持语法，保留。
DROP TABLE IF EXISTS `bbs_page_template_release_outbox`;
DROP TABLE IF EXISTS `bbs_page_template_revision`;

-- bbs_page_template.published_at
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_page_template' AND COLUMN_NAME = 'published_at');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_page_template` DROP COLUMN `published_at`',
    'SELECT ''bbs_page_template.published_at not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_page_template.published_version_id
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_page_template' AND COLUMN_NAME = 'published_version_id');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_page_template` DROP COLUMN `published_version_id`',
    'SELECT ''bbs_page_template.published_version_id not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_page_template.draft_version_id
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_page_template' AND COLUMN_NAME = 'draft_version_id');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_page_template` DROP COLUMN `draft_version_id`',
    'SELECT ''bbs_page_template.draft_version_id not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
