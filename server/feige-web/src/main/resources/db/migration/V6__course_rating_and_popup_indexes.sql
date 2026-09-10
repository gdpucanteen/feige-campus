-- ============================================
-- V6: 课程评价专属特性 + 基础设施补充
-- 1. bbs_ratinglike 表增加 is_dislike 字段（课程评价点踩功能）
-- 2. 补充 bbs_popupnoremind 表索引（进群弹窗查询优化）
--
-- 【v6-r1 复审修复（V6-R1-1, P0）前置于本文件】
-- 原文件为全链仅存的两条裸 DDL，但 bbs_ratinglike / bbs_popupnoremind 在
-- V1~V38 与 docker/mysql/init 全部建表路径中均无 CREATE TABLE（audit C-8
-- 遗留表，仅 V4 对后者做过守卫补列），全新空库执行到本迁移必报
-- Table doesn't exist 使 Flyway 中止。现改写为 V32~V38 同款的
-- information_schema 探测 + PREPARE/EXECUTE 守卫风格：表存在才执行，
-- 不存在则输出 info 跳过——全新空库两条语句均为 no-op，不阻断迁移链；
-- 手工建过这两张表的遗留库仍能补齐列/索引（语义与原语句一致）。
-- ============================================

-- ============================================
-- 课程评价: 点赞记录表增加 is_dislike 字段
-- is_dislike=0 表示点赞, is_dislike=1 表示点踩
-- bbs_ratinglike 为遗留表，全链无建表 DDL（audit C-8），表存在才补列
-- ============================================
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_ratinglike');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_ratinglike' AND COLUMN_NAME = 'is_dislike');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_ratinglike table not found, skipped (legacy table, no DDL in chain, audit C-8)'' AS info',
    IF(@col_exists > 0,
        'SELECT ''bbs_ratinglike.is_dislike already exists'' AS info',
        'ALTER TABLE `bbs_ratinglike` ADD COLUMN `is_dislike` TINYINT DEFAULT 0 COMMENT ''0=点赞 1=点踩'''));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ============================================
-- 进群弹窗: 为 popupnoremind 查询添加联合索引
-- bbs_popupnoremind 为遗留表，全链无建表 DDL（audit C-8）；
-- 其 user_id / popup_type / school_id 三列由 V4 守卫补齐（同样仅表存在时），
-- 故此处守卫表存在 + 索引不存在即可，无需再探列
-- ============================================
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_popupnoremind');
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_popupnoremind'
      AND INDEX_NAME = 'idx_popupnoremind_user_type_school');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_popupnoremind table not found, skipped (legacy table, no DDL in chain, audit C-8)'' AS info',
    IF(@idx_exists > 0,
        'SELECT ''idx_popupnoremind_user_type_school already exists'' AS info',
        'ALTER TABLE `bbs_popupnoremind` ADD INDEX `idx_popupnoremind_user_type_school` (`user_id`, `popup_type`, `school_id`)'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
