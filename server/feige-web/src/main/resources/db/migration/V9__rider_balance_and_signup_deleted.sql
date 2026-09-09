-- ============================================
-- V9: 骑手余额字段 + SignUpActivity 软删除列
-- 创建时间: 2026-07-17
--
-- 【V38 前置于修复历史语法，已有环境需 flyway:repair 重算 checksum】
-- 原文件使用 MariaDB 专属的 `ADD COLUMN IF NOT EXISTS` / `CREATE INDEX IF NOT EXISTS`
-- 语法，MySQL 8.4 不支持，全新安装 Flyway 必失败。现原地改写为项目 V32~V37 的
-- information_schema 探测 + PREPARE/EXECUTE 幂等风格（语义不变）。
-- bbs_errand_rider 由 V1 基线保证存在；sign_up_activity 为遗留表（V1 无建表 DDL，
-- audit C-8），表存在才补列/索引。
-- ============================================

-- 2.3修复: 为跑腿骑手表添加余额字段（V2中被注释掉，此处补上）
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_rider' AND COLUMN_NAME = 'balance');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_errand_rider` ADD COLUMN `balance` DECIMAL(10,2) DEFAULT 0.00 COMMENT ''可用余额''',
    'SELECT ''bbs_errand_rider.balance already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_rider' AND COLUMN_NAME = 'total_income');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_errand_rider` ADD COLUMN `total_income` DECIMAL(10,2) DEFAULT 0.00 COMMENT ''累计收入''',
    'SELECT ''bbs_errand_rider.total_income already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_rider' AND COLUMN_NAME = 'total_orders');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_errand_rider` ADD COLUMN `total_orders` INT DEFAULT 0 COMMENT ''累计完成订单数''',
    'SELECT ''bbs_errand_rider.total_orders already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_rider' AND COLUMN_NAME = 'rating');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_errand_rider` ADD COLUMN `rating` DOUBLE DEFAULT 5.0 COMMENT ''骑手评分''',
    'SELECT ''bbs_errand_rider.rating already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2.4修复: SignUpActivity 表添加软删除列（17个实体中唯一缺失deleted字段的）
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sign_up_activity');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sign_up_activity' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''sign_up_activity table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE `sign_up_activity` ADD COLUMN `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''sign_up_activity.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sign_up_activity' AND INDEX_NAME = 'idx_signup_activity_deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''sign_up_activity table not found, skipped'' AS info',
    IF(@idx_exists = 0,
        'ALTER TABLE `sign_up_activity` ADD INDEX `idx_signup_activity_deleted` (`deleted`)',
        'SELECT ''idx_signup_activity_deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
