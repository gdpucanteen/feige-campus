-- U54: 回滚 V54__drop_comment_school_id_dead_column.sql
-- 还原: bbs_comment.school_id 列 + idx_comment_school_id 索引（列定义与 V3 原文一致）
--       + bbs_user.idx_user_phone_hash（V13 冗余索引）。
--
-- 【v6-r1 修复（V6-R1-2, P1）模式】MySQL 8.4 不支持 `DROP COLUMN IF EXISTS` /
-- `ADD COLUMN IF NOT EXISTS` 等 MariaDB 专属语法；统一使用 information_schema 探测 +
-- PREPARE/EXECUTE 幂等守卫（对齐 U13/U38/U50）。
--
-- ⚠️ 数据不可自动恢复: V54 删除 school_id 列时其历史值一并丢失。本回滚只还原结构
--    （列默认值 0），多租户历史回填需重跑 V3 的关联回填语句 — 已内置于本文件第 2 步
--    之后（bbs_comment.contentId = bbs_content.contentId → school_id = schoolId，
--    仅回填仍为 0 的行，可重复执行）。

-- ===== 1) bbs_comment: 守卫重新添加 school_id 列（V3 原定义） =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND COLUMN_NAME = 'school_id');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_comment` ADD COLUMN `school_id` INT NOT NULL DEFAULT 0 COMMENT ''学校ID(多租户)''',
    'SELECT ''bbs_comment.school_id already exists, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== 2) 历史数据回填（重跑 V3 的关联回填语句，天然幂等） =====
UPDATE bbs_comment c
INNER JOIN bbs_content ct ON c.contentId = ct.contentId
SET c.school_id = ct.schoolId
WHERE c.school_id = 0;

-- ===== 3) bbs_comment: 守卫重新添加 idx_comment_school_id =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND INDEX_NAME = 'idx_comment_school_id');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_comment` ADD INDEX `idx_comment_school_id` (`school_id`)',
    'SELECT ''idx_comment_school_id already exists, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== 4) bbs_user: 守卫重新添加 V13 冗余索引 idx_user_phone_hash =====
SET @idx_dup_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND INDEX_NAME = 'idx_user_phone_hash');
SET @sql = IF(@idx_dup_exists = 0,
    'ALTER TABLE `bbs_user` ADD INDEX `idx_user_phone_hash` (`phoneHash`)',
    'SELECT ''idx_user_phone_hash already exists, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
