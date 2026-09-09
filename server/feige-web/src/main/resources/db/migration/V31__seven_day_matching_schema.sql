-- Complete the seven-day matching schema migrated from the legacy cloud function.
-- V13 created a legacy one-row-per-user couple table. Keep its data readable while
-- adding the fields used by the current service and the missing person/square tables.
--
-- 【V38 前置于修复历史语法，已有环境需 flyway:repair 重算 checksum】
-- 原文件使用 MariaDB 专属的 `ADD COLUMN IF NOT EXISTS` 语法，MySQL 8.4 不支持，
-- 全新安装 Flyway 必失败。现原地改写为项目 V32~V37 的 information_schema 探测 +
-- PREPARE/EXECUTE 幂等风格（语义不变）。bbs_seven_day_couple 由 V13 建表保证存在；
-- 原"DROP INDEX + ADD KEY"合并语句拆分为逐索引幂等探测。

CREATE TABLE IF NOT EXISTS `bbs_seven_day_person` (
    `id` VARCHAR(32) PRIMARY KEY,
    `user_id` VARCHAR(32) NOT NULL,
    `school_id` INT NOT NULL,
    `batch_num` VARCHAR(64) NOT NULL,
    `sex` VARCHAR(16) NOT NULL,
    `education` VARCHAR(32) NOT NULL,
    `nickname` VARCHAR(128) DEFAULT NULL,
    `square_state` TINYINT NOT NULL DEFAULT 1,
    `square_pair_state` TINYINT NOT NULL DEFAULT 0,
    `square_like_num` INT NOT NULL DEFAULT 0,
    `square_popup_state` TINYINT NOT NULL DEFAULT 0,
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY `uk_seven_day_person_user_batch` (`school_id`, `batch_num`, `user_id`),
    KEY `idx_seven_day_person_square` (`school_id`, `batch_num`, `square_state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='七日情侣报名人员';

CREATE TABLE IF NOT EXISTS `bbs_seven_day_square` (
    `id` VARCHAR(32) PRIMARY KEY,
    `user_id` VARCHAR(32) NOT NULL,
    `school_id` INT NOT NULL,
    `batch_num` VARCHAR(64) NOT NULL,
    `target_user_id` VARCHAR(32) NOT NULL,
    `like_state` TINYINT NOT NULL DEFAULT 1,
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY `uk_seven_day_square_pair` (`school_id`, `batch_num`, `user_id`, `target_user_id`),
    KEY `idx_seven_day_square_target` (`school_id`, `batch_num`, `target_user_id`, `like_state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='七日情侣心动记录';

-- ===== bbs_seven_day_couple 补列（幂等，逐列探测） =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND COLUMN_NAME = 'batch_num');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_seven_day_couple` ADD COLUMN `batch_num` VARCHAR(64) DEFAULT NULL AFTER `school_id`',
    'SELECT ''bbs_seven_day_couple.batch_num already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND COLUMN_NAME = 'boy_user_id');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_seven_day_couple` ADD COLUMN `boy_user_id` VARCHAR(32) DEFAULT NULL AFTER `batch_num`',
    'SELECT ''bbs_seven_day_couple.boy_user_id already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND COLUMN_NAME = 'boy_nickname');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_seven_day_couple` ADD COLUMN `boy_nickname` VARCHAR(128) DEFAULT NULL AFTER `boy_user_id`',
    'SELECT ''bbs_seven_day_couple.boy_nickname already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND COLUMN_NAME = 'girl_user_id');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_seven_day_couple` ADD COLUMN `girl_user_id` VARCHAR(32) DEFAULT NULL AFTER `boy_nickname`',
    'SELECT ''bbs_seven_day_couple.girl_user_id already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND COLUMN_NAME = 'girl_nickname');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_seven_day_couple` ADD COLUMN `girl_nickname` VARCHAR(128) DEFAULT NULL AFTER `girl_user_id`',
    'SELECT ''bbs_seven_day_couple.girl_nickname already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND COLUMN_NAME = 'couple_name');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_seven_day_couple` ADD COLUMN `couple_name` VARCHAR(128) DEFAULT NULL AFTER `girl_nickname`',
    'SELECT ''bbs_seven_day_couple.couple_name already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND COLUMN_NAME = 'square_pair');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_seven_day_couple` ADD COLUMN `square_pair` TINYINT DEFAULT NULL AFTER `couple_name`',
    'SELECT ''bbs_seven_day_couple.square_pair already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

ALTER TABLE `bbs_seven_day_couple`
    MODIFY COLUMN `user_id` VARCHAR(32) NULL;

-- 原单列唯一键 uk_seven_day_user 改为配对维度唯一键 + 双侧查询索引（逐索引幂等探测）
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND INDEX_NAME = 'uk_seven_day_user');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_seven_day_couple` DROP INDEX `uk_seven_day_user`',
    'SELECT ''uk_seven_day_user not found, drop skipped'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND INDEX_NAME = 'uk_seven_day_couple_pair');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_seven_day_couple` ADD UNIQUE KEY `uk_seven_day_couple_pair` (`school_id`, `batch_num`, `boy_user_id`, `girl_user_id`)',
    'SELECT ''uk_seven_day_couple_pair already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND INDEX_NAME = 'idx_seven_day_couple_user');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_seven_day_couple` ADD KEY `idx_seven_day_couple_user` (`school_id`, `batch_num`, `boy_user_id`)',
    'SELECT ''idx_seven_day_couple_user already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_seven_day_couple' AND INDEX_NAME = 'idx_seven_day_couple_girl');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_seven_day_couple` ADD KEY `idx_seven_day_couple_girl` (`school_id`, `batch_num`, `girl_user_id`)',
    'SELECT ''idx_seven_day_couple_girl already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
