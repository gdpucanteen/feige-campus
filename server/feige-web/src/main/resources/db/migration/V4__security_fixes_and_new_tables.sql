-- ============================================
-- V4: 安全修复 + 逻辑删除补全 + 新业务表
-- 创建时间: 2026-07-16
-- ============================================

-- ============================================
-- Deep-D1: 取消注释骑手余额字段（之前被注释掉了）
-- ============================================
ALTER TABLE `bbs_errand_rider` ADD COLUMN IF NOT EXISTS `balance` DECIMAL(10,2) DEFAULT 0.00 COMMENT '可用余额';
ALTER TABLE `bbs_errand_rider` ADD COLUMN IF NOT EXISTS `total_income` DECIMAL(10,2) DEFAULT 0.00 COMMENT '累计收入';
ALTER TABLE `bbs_errand_rider` ADD COLUMN IF NOT EXISTS `total_orders` INT DEFAULT 0 COMMENT '累计完成订单数';
ALTER TABLE `bbs_errand_rider` ADD COLUMN IF NOT EXISTS `rating` DOUBLE DEFAULT 5.0 COMMENT '骑手评分';

-- ============================================
-- Bug-C2: 抽奖参与表唯一索引（防竞态重复参与）
-- ============================================
CREATE UNIQUE INDEX IF NOT EXISTS uk_lottery_participant 
    ON bbs_lottery_participant(lottery_id, user_id);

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
-- 任务 #15: 完善弹窗表
-- ============================================
ALTER TABLE `bbs_popupnoremind` ADD COLUMN IF NOT EXISTS `user_id` VARCHAR(32) NOT NULL DEFAULT '' COMMENT '用户ID';
ALTER TABLE `bbs_popupnoremind` ADD COLUMN IF NOT EXISTS `popup_type` VARCHAR(32) COMMENT '弹窗类型';
ALTER TABLE `bbs_popupnoremind` ADD COLUMN IF NOT EXISTS `school_id` BIGINT COMMENT '学校ID';
CREATE INDEX IF NOT EXISTS idx_popup_user ON bbs_popupnoremind(user_id);

-- ============================================
-- 审查 #0-2: BbsConfig 配置中心表结构补全
-- ============================================
ALTER TABLE `bbs_bbsconfig` ADD COLUMN IF NOT EXISTS `school_id` BIGINT DEFAULT 0 COMMENT '学校ID(0=全站)';
ALTER TABLE `bbs_bbsconfig` ADD COLUMN IF NOT EXISTS `config_key` VARCHAR(64) NOT NULL DEFAULT '' COMMENT '配置键';
ALTER TABLE `bbs_bbsconfig` ADD COLUMN IF NOT EXISTS `config_value` TEXT COMMENT '配置值(JSON)';
ALTER TABLE `bbs_bbsconfig` ADD COLUMN IF NOT EXISTS `description` VARCHAR(256) COMMENT '配置描述';
CREATE UNIQUE INDEX IF NOT EXISTS uk_bbsconfig_key ON bbs_bbsconfig(school_id, config_key);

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
ALTER TABLE `bbs_sign` ADD COLUMN IF NOT EXISTS `user_id` VARCHAR(32) NOT NULL DEFAULT '' COMMENT '用户ID';
ALTER TABLE `bbs_sign` ADD COLUMN IF NOT EXISTS `sign_time` DATETIME COMMENT '签到时间';
ALTER TABLE `bbs_sign` ADD COLUMN IF NOT EXISTS `consecutive_days` INT DEFAULT 0 COMMENT '连续签到天数';
ALTER TABLE `bbs_sign` ADD COLUMN IF NOT EXISTS `reward_score` INT DEFAULT 0 COMMENT '获得积分';
CREATE INDEX IF NOT EXISTS idx_sign_user_time ON bbs_sign(user_id, sign_time);
