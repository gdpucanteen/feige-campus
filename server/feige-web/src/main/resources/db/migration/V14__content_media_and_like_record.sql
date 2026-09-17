-- ============================================
-- V14: BUG-P2-21 帖子媒体字段 + BUG-P2-1 点赞记录表
-- 工程师A: 内容域核心修复
--
-- 【V38 前置于修复历史语法，已有环境需 flyway:repair 重算 checksum】
-- 原文件使用 MariaDB 专属的 `ADD COLUMN IF NOT EXISTS` 语法，MySQL 8.4 不支持，
-- 全新安装 Flyway 必失败。现原地改写为项目 V32~V37 的 information_schema 探测 +
-- PREPARE/EXECUTE 幂等风格（语义不变）。bbs_content 由 V1 基线保证存在。
-- ============================================

-- ============================================
-- BUG-P2-21: bbs_content 新增结构化媒体字段
-- ============================================
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND COLUMN_NAME = 'mediaUrls');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_content` ADD COLUMN `mediaUrls` TEXT COMMENT ''结构化媒体URL(JSON数组)'' AFTER `contentUrl`',
    'SELECT ''bbs_content.mediaUrls already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND COLUMN_NAME = 'mediaType');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_content` ADD COLUMN `mediaType` INT DEFAULT 0 COMMENT ''媒体类型: 0=无/1=图片/2=视频'' AFTER `mediaUrls`',
    'SELECT ''bbs_content.mediaType already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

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
