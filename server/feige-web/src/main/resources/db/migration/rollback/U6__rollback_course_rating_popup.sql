-- U6: 回滚 V6__course_rating_and_popup_indexes.sql
-- 回滚: 移除 ratinglike.is_dislike 字段、popupnoremind 索引
-- 【v6-r1 修复（V6-R1-2, P1）前置于本文件】原 `DROP INDEX IF EXISTS ... ON ...` /
-- `DROP COLUMN IF EXISTS` 为 MariaDB 专属语法，MySQL 8.4 不支持；现改写为
-- information_schema 探测 + PREPARE/EXECUTE 幂等守卫（对齐 U38）。
-- 注意: bbs_ratinglike / bbs_popupnoremind 均为遗留表，V1~V38 无建表 DDL（audit C-8），
-- 表不存在时守卫 COUNT=0 自然跳过，与 V6 的守卫语义对称。

-- idx_popupnoremind_user_type_school
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_popupnoremind' AND INDEX_NAME = 'idx_popupnoremind_user_type_school');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_popupnoremind` DROP INDEX `idx_popupnoremind_user_type_school`',
    'SELECT ''idx_popupnoremind_user_type_school not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_ratinglike.is_dislike
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_ratinglike' AND COLUMN_NAME = 'is_dislike');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_ratinglike` DROP COLUMN `is_dislike`',
    'SELECT ''bbs_ratinglike.is_dislike not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
