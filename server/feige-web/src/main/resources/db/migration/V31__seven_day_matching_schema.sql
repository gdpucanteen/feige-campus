-- Complete the seven-day matching schema migrated from the legacy cloud function.
-- V13 created a legacy one-row-per-user couple table. Keep its data readable while
-- adding the fields used by the current service and the missing person/square tables.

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

ALTER TABLE `bbs_seven_day_couple`
    MODIFY COLUMN `user_id` VARCHAR(32) NULL,
    ADD COLUMN IF NOT EXISTS `batch_num` VARCHAR(64) DEFAULT NULL AFTER `school_id`,
    ADD COLUMN IF NOT EXISTS `boy_user_id` VARCHAR(32) DEFAULT NULL AFTER `batch_num`,
    ADD COLUMN IF NOT EXISTS `boy_nickname` VARCHAR(128) DEFAULT NULL AFTER `boy_user_id`,
    ADD COLUMN IF NOT EXISTS `girl_user_id` VARCHAR(32) DEFAULT NULL AFTER `boy_nickname`,
    ADD COLUMN IF NOT EXISTS `girl_nickname` VARCHAR(128) DEFAULT NULL AFTER `girl_user_id`,
    ADD COLUMN IF NOT EXISTS `couple_name` VARCHAR(128) DEFAULT NULL AFTER `girl_nickname`,
    ADD COLUMN IF NOT EXISTS `square_pair` TINYINT DEFAULT NULL AFTER `couple_name`;

ALTER TABLE `bbs_seven_day_couple`
    DROP INDEX `uk_seven_day_user`,
    ADD UNIQUE KEY `uk_seven_day_couple_pair` (`school_id`, `batch_num`, `boy_user_id`, `girl_user_id`),
    ADD KEY `idx_seven_day_couple_user` (`school_id`, `batch_num`, `boy_user_id`),
    ADD KEY `idx_seven_day_couple_girl` (`school_id`, `batch_num`, `girl_user_id`);
