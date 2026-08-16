-- P3-18: 表情回应 — Admire 表扩展 reactionType 字段
-- 支持多表情回应（Discourse 式），不破坏现有 isLike 字段

ALTER TABLE `bbs_admire` ADD COLUMN `reaction_type` VARCHAR(20) DEFAULT NULL COMMENT '表情类型: like/dislike/love/haha/wow/sad/angry' AFTER `isLike`;
ALTER TABLE `bbs_admire` ADD INDEX `idx_reaction` (`reaction_type`);

-- P3-20: 已解决标记 — Content 表扩展 isSolved 字段
-- 用于悬赏帖标记已解决，沉淀校园知识库
ALTER TABLE `bbs_content` ADD COLUMN `isSolved` INT DEFAULT 0 COMMENT '是否已解决: 0=否 1=已解决' AFTER `isTop`;
ALTER TABLE `bbs_content` ADD INDEX `idx_isSolved` (`isSolved`);

-- P3-21: 话题深度运营 — 话题表和话题订阅表
CREATE TABLE IF NOT EXISTS `bbs_topic` (
    `id`            VARCHAR(64)   NOT NULL COMMENT '话题ID',
    `name`          VARCHAR(100)  NOT NULL COMMENT '话题名称',
    `description`   VARCHAR(500)  DEFAULT NULL COMMENT '话题简介',
    `icon_url`      VARCHAR(512)  DEFAULT NULL COMMENT '话题图标',
    `post_count`    INT           NOT NULL DEFAULT 0 COMMENT '帖子数',
    `subscribe_count` INT        NOT NULL DEFAULT 0 COMMENT '订阅数',
    `is_official`   TINYINT       NOT NULL DEFAULT 0 COMMENT '是否官方话题: 0=否 1=是',
    `state`         TINYINT       NOT NULL DEFAULT 0 COMMENT '0=启用 1=禁用',
    `create_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_name` (`name`),
    KEY `idx_official` (`is_official`),
    KEY `idx_state` (`state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='话题表';

CREATE TABLE IF NOT EXISTS `bbs_topic_subscribe` (
    `id`            VARCHAR(64)   NOT NULL COMMENT '记录ID',
    `user_id`       VARCHAR(32)   NOT NULL COMMENT '用户ID',
    `topic_id`      VARCHAR(64)   NOT NULL COMMENT '话题ID',
    `create_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_topic` (`user_id`, `topic_id`),
    KEY `idx_user` (`user_id`),
    KEY `idx_topic` (`topic_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='话题订阅关系表';
