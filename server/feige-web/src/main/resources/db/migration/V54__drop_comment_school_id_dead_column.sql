-- V54: V6-R1-6 修复 — bbs_comment.school_id 死列清理 + bbs_user 手机号哈希双索引去重
--      (docs/operations/KNOWN-ISSUES-AND-OPS.md 登记簿 V6-R1-6)
--
-- 背景:
--   ① bbs_comment.school_id 为死列: V3 补的 `school_id` 列 + `idx_comment_school_id` 索引
--      在 Comment.java 实体中无任何 @TableField 映射，全仓（实体/Mapper/XML/原生 SQL）无任何
--      消费者 — 纯写放大（每条评论写入维护一列一索引）+ schema 噪音。
--   ② bbs_user 手机号哈希双索引: V1 基线建 `idx_phoneHash(phoneHash)`，V13 又建
--      `idx_user_phone_hash(phoneHash)` — 同列同序完全冗余（本库既有先例: V38 曾删除 V10
--      重复旧索引）。二者完全等价，删后到者（V13）保留先到者（V1），查询计划不受影响。
--
-- 内容:
--   1) bbs_comment 守卫删除 idx_comment_school_id 索引（先删索引再删列，避免列删除时隐式
--      连带删索引造成守卫探测失真）；
--   2) bbs_comment 守卫删除 school_id 列（列定义与 V3 一致: INT NOT NULL DEFAULT 0）；
--   3) bbs_user 守卫删除 idx_user_phone_hash（V13 冗余索引，保留 V1 idx_phoneHash）。
--
-- 幂等性: 全部 DDL 经 information_schema 守卫 + PREPARE/EXECUTE（V38~V53 同款模式），
--          重复执行无副作用；列/索引任一已不存在时打印提示并跳过。
-- 回滚:    rollback/U54__rollback_drop_comment_school_id.sql（守卫式重新加列加索引，
--          列定义与 V3 原文一致；历史数据不可恢复 — 回滚仅还原结构，school_id 回填需重跑
--          V3 的 UPDATE ... JOIN bbs_content 回填语句，见 U54 头注释）。
-- 代码侧:  Comment.java 实体本就无 school_id 字段（V6-R1-6 登记时已核实），删列不影响任何
--          Java 代码路径；无实体/接口/前端消费该列，可直接随常规发布窗口执行。

-- ===== 1) bbs_comment: 守卫删除 idx_comment_school_id =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND INDEX_NAME = 'idx_comment_school_id');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_comment` DROP INDEX `idx_comment_school_id`',
    'SELECT ''idx_comment_school_id not exists, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== 2) bbs_comment: 守卫删除 school_id 死列 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND COLUMN_NAME = 'school_id');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_comment` DROP COLUMN `school_id`',
    'SELECT ''bbs_comment.school_id not exists, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== 3) bbs_user: 守卫删除 V13 冗余索引 idx_user_phone_hash（保留 V1 idx_phoneHash） =====
SET @idx_dup_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND INDEX_NAME = 'idx_user_phone_hash');
SET @sql = IF(@idx_dup_exists > 0,
    'ALTER TABLE `bbs_user` DROP INDEX `idx_user_phone_hash`',
    'SELECT ''idx_user_phone_hash not exists, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
