-- ============================================
-- V5: 服务层竞态条件修复
-- 创建时间: 2026-07-16
-- 修复项: S6(关注唯一约束), S7(报名名额原子计数)
--
-- 【V38 前置于修复历史语法，已有环境需 flyway:repair 重算 checksum】
-- 原文件使用 MariaDB 专属的 `CREATE UNIQUE INDEX IF NOT EXISTS` / `ADD COLUMN IF NOT EXISTS`
-- 语法，MySQL 8.4 不支持，全新安装 Flyway 必失败。现原地改写为项目 V32~V37 的
-- information_schema 探测 + PREPARE/EXECUTE 幂等风格（语义不变）。
-- sign_up_activity 为遗留表（V1 无建表 DDL，audit C-8），表存在才执行补列/回填。
-- ============================================

-- ============================================
-- S6: 关注关系唯一约束 — 防止并发重复关注（bbs_focus 由 V1 基线保证存在）
-- ============================================
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_focus' AND INDEX_NAME = 'uk_focus_uid_tid');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_focus` ADD UNIQUE KEY `uk_focus_uid_tid` (`uid`, `tid`)',
    'SELECT ''uk_focus_uid_tid already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ============================================
-- S7: 报名活动当前报名人数字段 — 原子名额控制
-- ============================================
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sign_up_activity');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sign_up_activity' AND COLUMN_NAME = 'current_count');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''sign_up_activity table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE `sign_up_activity` ADD COLUMN `current_count` INT NOT NULL DEFAULT 0 COMMENT ''当前已报名人数(原子计数)''',
        'SELECT ''sign_up_activity.current_count already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 初始化 current_count 为已有有效报名数（表存在才执行；bbs_signupinfo 由 V32 兜底建表，
-- 回填时若该表不存在同样跳过 — 依赖 SQL 内联判断无法表达，改为双层守卫:
-- 外层看 sign_up_activity，内层经 information_schema 动态拼接）
SET @signupinfo_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_signupinfo');
SET @sql = IF(@tbl_exists = 0 OR @signupinfo_exists = 0,
    'SELECT ''sign_up_activity/bbs_signupinfo table not found, backfill skipped'' AS info',
    'UPDATE `sign_up_activity` a SET a.current_count = (SELECT COUNT(*) FROM `bbs_signupinfo` s WHERE s.activityId = a.id AND s.state IN (0, 1)) WHERE a.current_count = 0');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
