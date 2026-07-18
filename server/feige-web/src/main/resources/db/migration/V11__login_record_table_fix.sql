-- ============================================
-- V11: 修复 bbs_loginrecord 表结构和列名
-- 创建时间: 2026-07-17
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
ALTER TABLE `bbs_loginrecord` ADD COLUMN IF NOT EXISTS `user_id` VARCHAR(32) NOT NULL DEFAULT '' COMMENT '用户ID';
ALTER TABLE `bbs_loginrecord` ADD COLUMN IF NOT EXISTS `login_ip` VARCHAR(64) COMMENT '登录IP';
ALTER TABLE `bbs_loginrecord` ADD COLUMN IF NOT EXISTS `login_type` INT COMMENT '登录类型';
ALTER TABLE `bbs_loginrecord` ADD COLUMN IF NOT EXISTS `device_info` VARCHAR(256) COMMENT '设备信息';

-- 如果旧的 camelCase 列存在，将数据迁移到 snake_case 列
-- 使用 UPDATE ... SET 安全迁移，不丢数据
UPDATE `bbs_loginrecord` SET `user_id` = `userId` WHERE `userId` IS NOT NULL AND (`user_id` IS NULL OR `user_id` = '');
UPDATE `bbs_loginrecord` SET `login_ip` = `loginIp` WHERE `loginIp` IS NOT NULL AND (`login_ip` IS NULL OR `login_ip` = '');
UPDATE `bbs_loginrecord` SET `login_type` = `loginType` WHERE `loginType` IS NOT NULL AND (`login_type` IS NULL);
UPDATE `bbs_loginrecord` SET `device_info` = `deviceInfo` WHERE `deviceInfo` IS NOT NULL AND (`device_info` IS NULL OR `device_info` = '');

CREATE INDEX IF NOT EXISTS `idx_login_user` ON `bbs_loginrecord`(`user_id`);
CREATE INDEX IF NOT EXISTS `idx_login_create` ON `bbs_loginrecord`(`create_time`);
