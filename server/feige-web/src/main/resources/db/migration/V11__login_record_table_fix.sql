-- ============================================
-- V11: 修复 bbs_loginrecord 表结构和列名
-- 创建时间: 2026-07-17
--
-- 【V38 前置于修复历史语法，已有环境需 flyway:repair 重算 checksum】
-- 原文件使用 MariaDB 专属的 `ADD COLUMN IF NOT EXISTS` / `CREATE INDEX IF NOT EXISTS`
-- 语法，MySQL 8.4 不支持，全新安装 Flyway 必失败。现原地改写为项目 V32~V37 的
-- information_schema 探测 + PREPARE/EXECUTE 幂等风格（语义不变）。
-- bbs_loginrecord 由 V1 基线保证存在（snake_case 列）；camelCase 旧列的数据迁移
-- UPDATE 仅在旧列真实存在时执行（新环境无旧列，直接跳过）。
-- ============================================

-- 确保登录记录表存在，列名使用 snake_case 对齐实体定义
CREATE TABLE IF NOT EXISTS `bbs_loginrecord` (
    `id` VARCHAR(32) PRIMARY KEY,
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `login_ip` VARCHAR(64) COMMENT '登录IP',
    `login_type` INT COMMENT '登录类型: 1=微信 2=手机号 3=管理员',
    `device_info` VARCHAR(256) COMMENT '设备信息',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX `idx_user_id` (`user_id`),
    INDEX `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='登录记录';

-- 如果表已存在但列名是 camelCase，添加 snake_case 列并迁移数据
-- (安全降级: 只在列不存在时添加)
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_loginrecord' AND COLUMN_NAME = 'user_id');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_loginrecord` ADD COLUMN `user_id` VARCHAR(32) NOT NULL DEFAULT '''' COMMENT ''用户ID''',
    'SELECT ''bbs_loginrecord.user_id already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_loginrecord' AND COLUMN_NAME = 'login_ip');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_loginrecord` ADD COLUMN `login_ip` VARCHAR(64) COMMENT ''登录IP''',
    'SELECT ''bbs_loginrecord.login_ip already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_loginrecord' AND COLUMN_NAME = 'login_type');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_loginrecord` ADD COLUMN `login_type` INT COMMENT ''登录类型''',
    'SELECT ''bbs_loginrecord.login_type already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_loginrecord' AND COLUMN_NAME = 'device_info');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_loginrecord` ADD COLUMN `device_info` VARCHAR(256) COMMENT ''设备信息''',
    'SELECT ''bbs_loginrecord.device_info already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 如果旧的 camelCase 列存在，将数据迁移到 snake_case 列
-- 使用 UPDATE ... SET 安全迁移，不丢数据；旧列不存在（新环境）时跳过
SET @legacy_col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_loginrecord' AND COLUMN_NAME = 'userId');
SET @sql = IF(@legacy_col_exists = 0,
    'SELECT ''legacy column userId not found, data migration skipped'' AS info',
    'UPDATE `bbs_loginrecord` SET `user_id` = `userId` WHERE `userId` IS NOT NULL AND (`user_id` IS NULL OR `user_id` = '''')');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @legacy_col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_loginrecord' AND COLUMN_NAME = 'loginIp');
SET @sql = IF(@legacy_col_exists = 0,
    'SELECT ''legacy column loginIp not found, data migration skipped'' AS info',
    'UPDATE `bbs_loginrecord` SET `login_ip` = `loginIp` WHERE `loginIp` IS NOT NULL AND (`login_ip` IS NULL OR `login_ip` = '''')');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @legacy_col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_loginrecord' AND COLUMN_NAME = 'loginType');
SET @sql = IF(@legacy_col_exists = 0,
    'SELECT ''legacy column loginType not found, data migration skipped'' AS info',
    'UPDATE `bbs_loginrecord` SET `login_type` = `loginType` WHERE `loginType` IS NOT NULL AND (`login_type` IS NULL)');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @legacy_col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_loginrecord' AND COLUMN_NAME = 'deviceInfo');
SET @sql = IF(@legacy_col_exists = 0,
    'SELECT ''legacy column deviceInfo not found, data migration skipped'' AS info',
    'UPDATE `bbs_loginrecord` SET `device_info` = `deviceInfo` WHERE `deviceInfo` IS NOT NULL AND (`device_info` IS NULL OR `device_info` = '''')');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_loginrecord' AND INDEX_NAME = 'idx_login_user');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_loginrecord` ADD INDEX `idx_login_user` (`user_id`)',
    'SELECT ''idx_login_user already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_loginrecord' AND INDEX_NAME = 'idx_login_create');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_loginrecord` ADD INDEX `idx_login_create` (`create_time`)',
    'SELECT ''idx_login_create already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
