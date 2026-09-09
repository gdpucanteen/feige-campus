-- V7: 支付记录添加 orderType 字段 + 二手交易添加唯一约束防重复接单
--
-- 【V38 前置于修复历史语法，已有环境需 flyway:repair 重算 checksum】
-- 原文件使用 MariaDB 专属的 `ADD COLUMN IF NOT EXISTS` / `CREATE INDEX IF NOT EXISTS` /
-- `ADD UNIQUE INDEX IF NOT EXISTS` 语法，MySQL 8.4（docker-compose 部署版本）不支持，
-- 全新安装 Flyway 必失败。现原地改写为项目 V32~V37 的 information_schema 探测 +
-- PREPARE/EXECUTE 幂等风格（语义不变）。三张目标表均由 V1 基线保证存在。

-- 支付记录表添加 orderType 列，用于存储订单类型(ORDER/SIGNUP/VIP/RECHARGE/SEVEN_DAY/SECONDHAND)
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_pay_record' AND COLUMN_NAME = 'orderType');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_pay_record` ADD COLUMN `orderType` VARCHAR(32) DEFAULT ''ORDER'' COMMENT ''订单类型: ORDER/SIGNUP/VIP/RECHARGE/SEVEN_DAY/SECONDHAND''',
    'SELECT ''bbs_pay_record.orderType column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 为 orderType 添加索引（支付回调时按 orderNum 查询后需读取 orderType 路由）
-- 已有 orderNum 索引则无需重复创建

-- 二手交易表添加 (publisher_id, order_state) 复合索引，加速"我的订单"查询
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order'
      AND INDEX_NAME = 'idx_secondhand_publisher_state');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_second_hand_order` ADD INDEX `idx_secondhand_publisher_state` (`publisher_id`, `order_state`)',
    'SELECT ''idx_secondhand_publisher_state already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 组局参与表添加 (party_id, user_id) 唯一约束，防止并发重复加入
-- 防御: 存在存量重复 (party_id, user_id) 时退化为普通索引（V32 同款模式，需人工去重后补唯一索引）
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_party_join'
      AND INDEX_NAME = 'uk_party_user');
SET @dup_count = (SELECT COUNT(*) FROM (
    SELECT party_id, user_id FROM `bbs_party_join`
    GROUP BY party_id, user_id HAVING COUNT(*) > 1 LIMIT 1) t);
SET @sql = IF(@idx_exists > 0,
    'SELECT ''uk_party_user already exists'' AS info',
    IF(@dup_count = 0,
        'ALTER TABLE `bbs_party_join` ADD UNIQUE KEY `uk_party_user` (`party_id`, `user_id`)',
        'ALTER TABLE `bbs_party_join` ADD INDEX `idx_party_user` (`party_id`, `user_id`)'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
