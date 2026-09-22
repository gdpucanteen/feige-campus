-- V24: P2/P3 性能优化索引 — 补充新字段索引
--
-- 【V38 前置于修复历史语法，已有环境需 flyway:repair 重算 checksum】
-- 原文件使用 MariaDB 专属的 `ADD INDEX IF NOT EXISTS` 语法，MySQL 8.4 不支持，
-- 全新安装 Flyway 必失败。现原地改写为项目 V32~V37 的 information_schema 探测 +
-- PREPARE/EXECUTE 幂等风格（索引名与列组合不变）。
-- 列存在性核对: bbs_content.isSolved 由 V23 添加、bbs_admire.reaction_type 由 V23 添加、
-- bbs_badge(category,state) 由 V22 建表、bbs_topic(state,post_count) 由 V23 建表 — 均先于本迁移。
-- 2026-09-21 修正: 原文写 postCount 是实体属性名而非物理列名(V23:18 为 post_count)，
-- 全新库上本迁移恒 ERROR 1072 并阻断 V25..V61；索引名保持不变以免改动守卫键。

-- P3-19: 转发帖查询 — contentType 索引
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND INDEX_NAME = 'idx_content_type');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_content` ADD INDEX `idx_content_type` (`contentType`)',
    'SELECT ''idx_content_type already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- P3-19: 转发数排序索引
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND INDEX_NAME = 'idx_content_forwardNum');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_content` ADD INDEX `idx_content_forwardNum` (`forwardNum`)',
    'SELECT ''idx_content_forwardNum already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- P3-20: 已解决帖子知识库查询 — 复合索引(schoolId + isSolved + contentState)
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND INDEX_NAME = 'idx_content_school_solved_state');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_content` ADD INDEX `idx_content_school_solved_state` (`schoolId`, `isSolved`, `contentState`)',
    'SELECT ''idx_content_school_solved_state already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- P2-15: @提及用户昵称查询（已有 idx_user_nickName, 补充精确匹配索引）
-- 已在 V19 中创建 idx_user_nickName, 无需重复

-- P3-18: 表情回应 — reaction_type 复合索引(优化按表情类型统计)
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_admire' AND INDEX_NAME = 'idx_admire_targetId_reaction');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_admire` ADD INDEX `idx_admire_targetId_reaction` (`targetId`, `reaction_type`)',
    'SELECT ''idx_admire_targetId_reaction already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- P2-12: 勋章查询 — 按分类+状态索引
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_badge' AND INDEX_NAME = 'idx_badge_category_state');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_badge` ADD INDEX `idx_badge_category_state` (`category`, `state`)',
    'SELECT ''idx_badge_category_state already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- P2-12: 用户勋章 — 按用户ID+勋章ID复合索引(已有唯一键, 无需重复)

-- P3-21: 话题帖数排序已有 idx_official, 补充按状态+帖数复合索引
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_topic' AND INDEX_NAME = 'idx_topic_state_postCount');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_topic` ADD INDEX `idx_topic_state_postCount` (`state`, `post_count`)',
    'SELECT ''idx_topic_state_postCount already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
