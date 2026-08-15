-- ============================================
-- 支付配置表 — 管理后台在线配置微信支付/随行付
-- 创建时间: 2026-07-15
-- ============================================
-- 注意: 此表的正式定义由 Flyway 迁移脚本管理:
--   server/feige-web/src/main/resources/db/migration/V2__add_payconfig_and_balance_tables.sql
-- 本文件仅作为参考文档和手动恢复用途，不应被任何自动化工具执行。
-- Flyway 是唯一的 DDL 执行入口，重复执行本文件不会产生冲突(均为 IF NOT EXISTS)，
-- 但应避免在 Docker init 或 CI 流程中引用此文件。
-- ============================================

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
