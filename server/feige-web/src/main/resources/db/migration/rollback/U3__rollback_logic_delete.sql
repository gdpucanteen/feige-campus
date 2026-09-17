-- U3: 回滚 V3__add_logic_delete_and_comment_school_id.sql
-- 回滚: 移除各表的 deleted 列和 school_id 列
-- 注意: 移除 deleted 列前需确认无业务依赖
-- 【v6-r1 修复（V6-R1-2, P1）前置于本文件】原 `DROP COLUMN IF EXISTS` 为 MariaDB
-- 专属语法，MySQL 8.4 不支持；现改写为 information_schema 探测 + PREPARE/EXECUTE
-- 幂等守卫（对齐 U38）。守卫查 information_schema，表本身不存在时 COUNT=0 自然跳过。

-- bbs_content.deleted
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_content` DROP COLUMN `deleted`',
    'SELECT ''bbs_content.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_comment.deleted
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_comment` DROP COLUMN `deleted`',
    'SELECT ''bbs_comment.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_comment.school_id
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND COLUMN_NAME = 'school_id');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_comment` DROP COLUMN `school_id`',
    'SELECT ''bbs_comment.school_id not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_plate.deleted
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_plate' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_plate` DROP COLUMN `deleted`',
    'SELECT ''bbs_plate.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_inform.deleted
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_inform' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_inform` DROP COLUMN `deleted`',
    'SELECT ''bbs_inform.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_errand_order.deleted
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_errand_order` DROP COLUMN `deleted`',
    'SELECT ''bbs_errand_order.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_task_order.deleted
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_task_order' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_task_order` DROP COLUMN `deleted`',
    'SELECT ''bbs_task_order.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_task_order_applicant.deleted
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_task_order_applicant' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_task_order_applicant` DROP COLUMN `deleted`',
    'SELECT ''bbs_task_order_applicant.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_secondhand.deleted
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_secondhand' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_secondhand` DROP COLUMN `deleted`',
    'SELECT ''bbs_secondhand.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_secondhand_chat.deleted
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_secondhand_chat' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_secondhand_chat` DROP COLUMN `deleted`',
    'SELECT ''bbs_secondhand_chat.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_party.deleted
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_party' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_party` DROP COLUMN `deleted`',
    'SELECT ''bbs_party.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_party_join.deleted
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_party_join' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_party_join` DROP COLUMN `deleted`',
    'SELECT ''bbs_party_join.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_party_kind.deleted
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_party_kind' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_party_kind` DROP COLUMN `deleted`',
    'SELECT ''bbs_party_kind.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_lottery_activity.deleted
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_activity' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_lottery_activity` DROP COLUMN `deleted`',
    'SELECT ''bbs_lottery_activity.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_lottery_prize.deleted
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_prize' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_lottery_prize` DROP COLUMN `deleted`',
    'SELECT ''bbs_lottery_prize.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_lottery_participant.deleted（若 U13 已先删表，守卫自然跳过）
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP COLUMN `deleted`',
    'SELECT ''bbs_lottery_participant.deleted not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
