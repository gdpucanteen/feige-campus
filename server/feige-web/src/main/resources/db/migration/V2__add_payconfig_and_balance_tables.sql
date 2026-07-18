-- ============================================
-- V2: 新增表 — 支付配置、骑手余额流水、二手骑手余额流水
-- 创建时间: 2026-07-16
-- ============================================

-- 支付配置表
CREATE TABLE IF NOT EXISTS `pay_config` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    `config_type` VARCHAR(20) NOT NULL COMMENT '配置类型: wechat=微信支付, tianque=随行付',
    `app_id` VARCHAR(64) DEFAULT NULL COMMENT '微信小程序AppID',
    `app_secret` VARCHAR(128) DEFAULT NULL COMMENT '微信小程序AppSecret',
    `mch_id` VARCHAR(32) DEFAULT NULL COMMENT '商户号',
    `api_v3_key` VARCHAR(64) DEFAULT NULL COMMENT 'APIv3密钥',
    `mch_serial_no` VARCHAR(128) DEFAULT NULL COMMENT '商户证书序列号',
    `private_key_content` TEXT DEFAULT NULL COMMENT '商户私钥文件内容(Base64编码)',
    `notify_url` VARCHAR(512) DEFAULT NULL COMMENT '支付回调URL',
    `refund_notify_url` VARCHAR(512) DEFAULT NULL COMMENT '退款回调URL',
    `transfer_notify_url` VARCHAR(512) DEFAULT NULL COMMENT '提现回调URL',
    `tianque_merchant_key` VARCHAR(256) DEFAULT NULL COMMENT '随行付商户密钥',
    `enabled` INT DEFAULT 0 COMMENT '是否启用: 0=禁用, 1=启用',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    INDEX `idx_config_type` (`config_type`),
    UNIQUE KEY `uk_config_type` (`config_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='支付配置表';

-- 跑腿骑手余额流水表
CREATE TABLE IF NOT EXISTS `bbs_rider_balance_record` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(UUID去横线)',
    `rider_id` VARCHAR(32) NOT NULL COMMENT '骑手ID(bbs_errand_rider.id)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID(bbs_user.userId)',
    `change_type` INT NOT NULL COMMENT '变动类型: 1=接单收入, 2=提现, 3=退款扣除, 4=管理员调整',
    `amount` DECIMAL(10,2) NOT NULL COMMENT '变动金额(正=收入, 负=支出)',
    `balance_after` DECIMAL(10,2) NOT NULL COMMENT '变动后余额',
    `order_id` VARCHAR(32) DEFAULT NULL COMMENT '关联订单ID',
    `description` VARCHAR(255) DEFAULT NULL COMMENT '备注说明',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    INDEX `idx_rider_id` (`rider_id`),
    INDEX `idx_user_id` (`user_id`),
    INDEX `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='跑腿骑手余额流水表';

-- 二手交易骑手余额流水表
CREATE TABLE IF NOT EXISTS `bbs_secondhand_balance_record` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(UUID去横线)',
    `rider_id` VARCHAR(32) NOT NULL COMMENT '骑手ID',
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `change_type` INT NOT NULL COMMENT '变动类型: 1=配送收入, 2=提现, 3=退款扣除, 4=管理员调整',
    `amount` DECIMAL(10,2) NOT NULL COMMENT '变动金额',
    `balance_after` DECIMAL(10,2) NOT NULL COMMENT '变动后余额',
    `order_id` VARCHAR(32) DEFAULT NULL COMMENT '关联订单ID',
    `description` VARCHAR(255) DEFAULT NULL COMMENT '备注说明',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    INDEX `idx_rider_id` (`rider_id`),
    INDEX `idx_user_id` (`user_id`),
    INDEX `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='二手交易骑手余额流水表';

-- 注: bbs_errand_rider 表的 balance/total_income/total_orders/rating 列
-- 已在 V4__security_fixes_and_new_tables.sql 和 V9__rider_balance_and_signup_derived_tables.sql 中创建
-- 此处不再重复 ALTER TABLE，避免误导
