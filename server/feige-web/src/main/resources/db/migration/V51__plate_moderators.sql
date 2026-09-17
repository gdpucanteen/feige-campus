-- V51: 版主任免（多版主支持）
-- 任命表与板块创建者(Plate.userId)并存，isModerator = 创建者 OR 任命命中
CREATE TABLE IF NOT EXISTS `bbs_plate_moderator` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(雪花)',
    `plate_id` VARCHAR(32) NOT NULL COMMENT '板块ID(bbs_plate.id)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '版主用户ID',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '任命时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_plate_moderator` (`plate_id`, `user_id`),
    KEY `idx_plate_moderator_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='板块版主任免表';
