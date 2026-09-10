-- ============================================
-- V4: 安全修复 + 逻辑删除补全 + 新业务表
-- 创建时间: 2026-07-16
--
-- 【V38 前置于修复历史语法，已有环境需 flyway:repair 重算 checksum】
-- 原文件使用 MariaDB 专属的 `ADD COLUMN IF NOT EXISTS` / `CREATE UNIQUE INDEX IF NOT EXISTS`
-- 语法，MySQL 8.4 不支持，全新安装 Flyway 必失败。现原地改写为项目 V32~V37 的
-- information_schema 探测 + PREPARE/EXECUTE 幂等风格（语义不变）。
-- 表存在性说明: bbs_errand_rider/bbs_bbsconfig/bbs_sign 由 V1 基线保证；
-- bbs_lottery_participant 在 V13 才建表（新环境本迁移跳过其唯一索引，唯一约束由
-- V13 建表语句内联的 `UNIQUE KEY uk_lottery_participant` 覆盖；V38 无任何 lottery
-- 语句，勿等其兜底——v6-r1 V6-R1-3）；bbs_popupnoremind 为遗留表无迁移 DDL
-- （audit C-8），表存在才补列。
-- ============================================

-- ============================================
-- Deep-D1: 取消注释骑手余额字段（之前被注释掉了）
-- ============================================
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

-- ============================================
-- Bug-C2: 抽奖参与表唯一索引（防竞态重复参与）
-- 表由 V13 建表（晚于本迁移），表存在才补索引；
-- 唯一约束不做重复数据退化（存量重复说明数据已违反防重语义，应人工去重后重放）
-- ============================================
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant');
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant'
      AND INDEX_NAME = 'uk_lottery_participant');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_lottery_participant table not found, skipped (V13 creates it with inline uk_lottery_participant)'' AS info',
    IF(@idx_exists > 0,
        'SELECT ''uk_lottery_participant already exists'' AS info',
        'ALTER TABLE `bbs_lottery_participant` ADD UNIQUE KEY `uk_lottery_participant` (`lottery_id`, `user_id`)'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ============================================
-- 任务 #1: 订阅消息记录表
-- ============================================
CREATE TABLE IF NOT EXISTS `bbs_subscription_log` (
    `id` BIGINT PRIMARY KEY AUTO_INCREMENT,
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `template_id` VARCHAR(64) COMMENT '模板ID',
    `message_kind` INT COMMENT '消息类型: 1=订单 5=订单内容 7=评论 8=互动 9=活动 10=通用',
    `content` VARCHAR(512) COMMENT '消息内容',
    `result_code` INT COMMENT '发送结果码',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    INDEX `idx_user_id` (`user_id`),
    INDEX `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='订阅消息发送日志';

-- ============================================
-- 任务 #3: 积分兑换商城表
-- ============================================
CREATE TABLE IF NOT EXISTS `bbs_exchange_item` (
    `id` BIGINT PRIMARY KEY AUTO_INCREMENT,
    `name` VARCHAR(128) NOT NULL COMMENT '商品名称',
    `description` VARCHAR(512) COMMENT '商品描述',
    `image_url` VARCHAR(256) COMMENT '商品图片',
    `points_required` INT NOT NULL COMMENT '所需积分',
    `stock` INT DEFAULT 0 COMMENT '库存',
    `limit_per_user` INT DEFAULT 1 COMMENT '每人限兑次数',
    `item_type` VARCHAR(32) COMMENT '商品类型',
    `is_active` TINYINT DEFAULT 1 COMMENT '是否上架',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX `idx_is_active` (`is_active`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='积分兑换商品';

CREATE TABLE IF NOT EXISTS `bbs_exchange_record` (
    `id` BIGINT PRIMARY KEY AUTO_INCREMENT,
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `item_id` BIGINT NOT NULL COMMENT '商品ID',
    `points_spent` INT NOT NULL COMMENT '消耗积分',
    `status` VARCHAR(16) DEFAULT 'completed' COMMENT '状态: completed/cancelled',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    INDEX `idx_user_id` (`user_id`),
    INDEX `idx_item_id` (`item_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='积分兑换记录';

-- ============================================
-- 任务 #5: 答题认证题库表
-- ============================================
CREATE TABLE IF NOT EXISTS `bbs_examine_question` (
    `id` BIGINT PRIMARY KEY AUTO_INCREMENT,
    `school_id` BIGINT COMMENT '学校ID(空=全站通用)',
    `question` VARCHAR(512) NOT NULL COMMENT '题目内容',
    `options` JSON COMMENT '选项列表',
    `correct_answer` VARCHAR(16) NOT NULL COMMENT '正确答案(A/B/C/D)',
    `is_active` TINYINT DEFAULT 1 COMMENT '是否启用',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    INDEX `idx_school_id` (`school_id`),
    INDEX `idx_is_active` (`is_active`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='答题认证题库';

-- ============================================
-- 任务 #15: 完善弹窗表（遗留表无迁移 DDL，表存在才补列/索引）
-- ============================================
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_popupnoremind');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_popupnoremind' AND COLUMN_NAME = 'user_id');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_popupnoremind table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE `bbs_popupnoremind` ADD COLUMN `user_id` VARCHAR(32) NOT NULL DEFAULT '''' COMMENT ''用户ID''',
        'SELECT ''bbs_popupnoremind.user_id already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_popupnoremind' AND COLUMN_NAME = 'popup_type');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_popupnoremind table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE `bbs_popupnoremind` ADD COLUMN `popup_type` VARCHAR(32) COMMENT ''弹窗类型''',
        'SELECT ''bbs_popupnoremind.popup_type already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_popupnoremind' AND COLUMN_NAME = 'school_id');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_popupnoremind table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE `bbs_popupnoremind` ADD COLUMN `school_id` BIGINT COMMENT ''学校ID''',
        'SELECT ''bbs_popupnoremind.school_id already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_popupnoremind' AND INDEX_NAME = 'idx_popup_user');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_popupnoremind table not found, skipped'' AS info',
    IF(@idx_exists = 0,
        'ALTER TABLE `bbs_popupnoremind` ADD INDEX `idx_popup_user` (`user_id`)',
        'SELECT ''idx_popup_user already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ============================================
-- 审查 #0-2: BbsConfig 配置中心表结构补全
-- ============================================
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_bbsconfig' AND COLUMN_NAME = 'school_id');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_bbsconfig` ADD COLUMN `school_id` BIGINT DEFAULT 0 COMMENT ''学校ID(0=全站)''',
    'SELECT ''bbs_bbsconfig.school_id already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_bbsconfig' AND COLUMN_NAME = 'config_key');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_bbsconfig` ADD COLUMN `config_key` VARCHAR(64) NOT NULL DEFAULT '''' COMMENT ''配置键''',
    'SELECT ''bbs_bbsconfig.config_key already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_bbsconfig' AND COLUMN_NAME = 'config_value');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_bbsconfig` ADD COLUMN `config_value` TEXT COMMENT ''配置值(JSON)''',
    'SELECT ''bbs_bbsconfig.config_value already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_bbsconfig' AND COLUMN_NAME = 'description');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_bbsconfig` ADD COLUMN `description` VARCHAR(256) COMMENT ''配置描述''',
    'SELECT ''bbs_bbsconfig.description already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 唯一索引（防御: 存量重复 (school_id, config_key) 时退化为普通索引，V32 同款模式）
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_bbsconfig' AND INDEX_NAME = 'uk_bbsconfig_key');
SET @dup_count = (SELECT COUNT(*) FROM (
    SELECT school_id, config_key FROM `bbs_bbsconfig` GROUP BY school_id, config_key HAVING COUNT(*) > 1 LIMIT 1) t);
SET @sql = IF(@idx_exists > 0,
    'SELECT ''uk_bbsconfig_key already exists'' AS info',
    IF(@dup_count = 0,
        'ALTER TABLE `bbs_bbsconfig` ADD UNIQUE KEY `uk_bbsconfig_key` (`school_id`, `config_key`)',
        'ALTER TABLE `bbs_bbsconfig` ADD INDEX `idx_bbsconfig_key` (`school_id`, `config_key`)'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ============================================
-- 审查#0-3: 热帖推荐去重表
-- ============================================
CREATE TABLE IF NOT EXISTS `bbs_hot_post_library` (
    `id` VARCHAR(32) PRIMARY KEY,
    `content_id` VARCHAR(32) NOT NULL COMMENT '帖子ID',
    `school_id` INT COMMENT '学校ID',
    `weight` INT DEFAULT 1 COMMENT '权重',
    `is_active` TINYINT DEFAULT 1 COMMENT '是否启用',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    INDEX `idx_school_active` (`school_id`, `is_active`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='热帖推荐库';

CREATE TABLE IF NOT EXISTS `bbs_hot_post_user` (
    `id` VARCHAR(32) PRIMARY KEY,
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `content_id` VARCHAR(32) NOT NULL COMMENT '帖子ID',
    `push_time` DATETIME COMMENT '推送时间',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    INDEX `idx_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='热帖用户推送记录';

-- ============================================
-- 签到打卡表补全（如果 bbs_sign 表缺少字段）
-- ============================================
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_sign' AND COLUMN_NAME = 'user_id');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_sign` ADD COLUMN `user_id` VARCHAR(32) NOT NULL DEFAULT '''' COMMENT ''用户ID''',
    'SELECT ''bbs_sign.user_id already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_sign' AND COLUMN_NAME = 'sign_time');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_sign` ADD COLUMN `sign_time` DATETIME COMMENT ''签到时间''',
    'SELECT ''bbs_sign.sign_time already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_sign' AND COLUMN_NAME = 'consecutive_days');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_sign` ADD COLUMN `consecutive_days` INT DEFAULT 0 COMMENT ''连续签到天数''',
    'SELECT ''bbs_sign.consecutive_days already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_sign' AND COLUMN_NAME = 'reward_score');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_sign` ADD COLUMN `reward_score` INT DEFAULT 0 COMMENT ''获得积分''',
    'SELECT ''bbs_sign.reward_score already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_sign' AND INDEX_NAME = 'idx_sign_user_time');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_sign` ADD INDEX `idx_sign_user_time` (`user_id`, `sign_time`)',
    'SELECT ''idx_sign_user_time already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
