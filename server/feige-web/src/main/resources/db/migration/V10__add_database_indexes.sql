-- ============================================
-- V10: 核心表数据库索引优化 (P5-P7)
-- 创建时间: 2026-07-17
-- 来源: 执行计划第十二章 性能&数据库优化
--
-- 【V38 前置于修复历史语法，已有环境需 flyway:repair 重算 checksum】
-- 原文件使用 MariaDB 专属的 `CREATE INDEX IF NOT EXISTS` 语法，MySQL 8.4 不支持，
-- 全新安装 Flyway 必失败。现原地改写为项目 V32~V37 的 information_schema 探测 +
-- PREPARE/EXECUTE 幂等风格（索引名与列组合不变）。目标表均由 V1 基线保证存在。
-- ============================================

-- P5: bbs_content 核心查询索引
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND INDEX_NAME = 'idx_content_school_state_time');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_content` ADD INDEX `idx_content_school_state_time` (`schoolId`, `contentState`, `createTime`)',
    'SELECT ''idx_content_school_state_time already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND INDEX_NAME = 'idx_content_user_id');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_content` ADD INDEX `idx_content_user_id` (`userId`)',
    'SELECT ''idx_content_user_id already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- P6: bbs_errand_order 核心查询索引
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND INDEX_NAME = 'idx_errand_school_state');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_errand_order` ADD INDEX `idx_errand_school_state` (`school_id`, `order_state`)',
    'SELECT ''idx_errand_school_state already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND INDEX_NAME = 'idx_errand_pub_state');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_errand_order` ADD INDEX `idx_errand_pub_state` (`publisher_id`, `order_state`)',
    'SELECT ''idx_errand_pub_state already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND INDEX_NAME = 'idx_errand_app_state');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_errand_order` ADD INDEX `idx_errand_app_state` (`applicant_id`, `order_state`)',
    'SELECT ''idx_errand_app_state already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- P7: bbs_comment / bbs_party 核心查询索引
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND INDEX_NAME = 'idx_comment_content_main');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_comment` ADD INDEX `idx_comment_content_main` (`contentId`, `isMain`, `commentState`)',
    'SELECT ''idx_comment_content_main already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_party' AND INDEX_NAME = 'idx_party_school_status');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_party` ADD INDEX `idx_party_school_status` (`school_id`, `status`)',
    'SELECT ''idx_party_school_status already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_party' AND INDEX_NAME = 'idx_party_user_id');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_party` ADD INDEX `idx_party_user_id` (`user_id`)',
    'SELECT ''idx_party_user_id already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
