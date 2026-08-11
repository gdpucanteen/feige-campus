-- ============================================
-- V14: BUG-P2-21 帖子媒体字段 + BUG-P2-1 点赞记录表
-- 工程师A: 内容域核心修复
-- ============================================

-- ============================================
-- BUG-P2-21: bbs_content 新增结构化媒体字段
-- ============================================
ALTER TABLE `bbs_content` ADD COLUMN IF NOT EXISTS `mediaUrls` TEXT COMMENT '结构化媒体URL(JSON数组)' AFTER `contentUrl`;
ALTER TABLE `bbs_content` ADD COLUMN IF NOT EXISTS `mediaType` INT DEFAULT 0 COMMENT '媒体类型: 0=无/1=图片/2=视频' AFTER `mediaUrls`;

-- ============================================
-- BUG-P2-1: 点赞/收藏记录持久化表
-- 将 Redis Set 中的点赞/收藏数据同步到 DB，防止 Redis 重启后数据丢失
-- ============================================
CREATE TABLE IF NOT EXISTS `bbs_like_record` (
    `id` VARCHAR(32) PRIMARY KEY,
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `content_id` VARCHAR(32) NOT NULL COMMENT '帖子ID',
    `record_type` INT NOT NULL DEFAULT 0 COMMENT '记录类型: 0=点赞, 1=收藏',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY `uk_user_content_type` (`user_id`, `content_id`, `record_type`),
    INDEX `idx_content_id` (`content_id`),
    INDEX `idx_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='点赞/收藏记录持久化表';
