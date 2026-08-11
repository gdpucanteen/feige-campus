-- ============================================
-- V13: 安全索引 + phoneHash 回填 + 新业务表 + i18n 国际化字段
-- 创建时间: 2026-08-09
-- 修复 Bug: DB-001, DB-002, DB-003, SVC-012, SVC-037, I18N-001
-- ============================================

-- ============================================
-- DB-002 / SVC-012: bbs_user.openId 添加唯一索引
-- 防止并发注册时 openId 重复
-- ============================================
-- 先清理重复的 openId 记录（保留最早创建的）
DELETE u1 FROM bbs_user u1
INNER JOIN bbs_user u2
ON u1.openId = u2.openId
AND u1.openId IS NOT NULL
AND u1.openId != ''
AND u1.userId > u2.userId;

-- 添加唯一索引
CREATE UNIQUE INDEX IF NOT EXISTS uk_user_openid ON bbs_user(openId);

-- ============================================
-- DB-001: phoneHash 回填
-- 从 phone 字段回填 phoneHash（HMAC-SHA256）
-- 注意: phone 字段存储 RSA 加密密文，无法直接计算 HMAC
-- 此迁移仅添加 phoneHash 字段（如不存在），实际回填需通过应用层脚本完成
-- ============================================
ALTER TABLE `bbs_user` ADD COLUMN IF NOT EXISTS `phoneHash` VARCHAR(128) DEFAULT NULL COMMENT '手机号HMAC哈希(用于等值查询)' AFTER `phone`;
CREATE INDEX IF NOT EXISTS idx_user_phone_hash ON bbs_user(phoneHash);

-- ============================================
-- SVC-037: bbs_school 添加 appSecret 字段
-- 从 School 表查询 appId 对应的 appSecret，而非全局配置
-- ============================================
ALTER TABLE `bbs_school` ADD COLUMN IF NOT EXISTS `appSecret` VARCHAR(128) DEFAULT NULL COMMENT '微信小程序appSecret' AFTER `appId`;

-- ============================================
-- DB-003: 补齐新业务表建表脚本
-- clock_in / lottery / blind_box / seven_day_couple / party 等表
-- ============================================

-- 打卡表
CREATE TABLE IF NOT EXISTS `bbs_clock_in` (
    `id` VARCHAR(32) PRIMARY KEY,
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `day_index` INT NOT NULL COMMENT '打卡天数序号',
    `state` TINYINT DEFAULT 0 COMMENT '状态: 0待支付 1已激活 2已过期',
    `pay_record_id` VARCHAR(32) COMMENT '支付记录ID',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY `uk_clock_in_user_day` (`user_id`, `day_index`),
    INDEX `idx_school_state` (`school_id`, `state`),
    INDEX `idx_state_create` (`state`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='打卡记录';

-- 抽奖表
CREATE TABLE IF NOT EXISTS `bbs_lottery` (
    `id` VARCHAR(32) PRIMARY KEY,
    `user_id` VARCHAR(32) NOT NULL COMMENT '发起者ID',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `title` VARCHAR(128) NOT NULL COMMENT '抽奖标题',
    `description` TEXT COMMENT '描述',
    `prize` VARCHAR(256) COMMENT '奖品',
    `min_participants` INT DEFAULT 2 COMMENT '最低参与人数',
    `max_participants` INT DEFAULT 100 COMMENT '最大参与人数',
    `state` TINYINT DEFAULT 0 COMMENT '状态: 0进行中 1已开奖 2已取消',
    `draw_time` DATETIME COMMENT '开奖时间',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX `idx_school_state` (`school_id`, `state`),
    INDEX `idx_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='抽奖活动';

-- 抽奖参与者表
CREATE TABLE IF NOT EXISTS `bbs_lottery_participant` (
    `id` BIGINT PRIMARY KEY AUTO_INCREMENT,
    `lottery_id` VARCHAR(32) NOT NULL COMMENT '抽奖ID',
    `user_id` VARCHAR(32) NOT NULL COMMENT '参与者ID',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY `uk_lottery_participant` (`lottery_id`, `user_id`),
    INDEX `idx_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='抽奖参与者';

-- 盲盒表
CREATE TABLE IF NOT EXISTS `bbs_blind_box` (
    `id` VARCHAR(32) PRIMARY KEY,
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `gender` TINYINT DEFAULT 0 COMMENT '性别: 0未知 1男 2女',
    `content` TEXT COMMENT '盲盒内容',
    `state` TINYINT DEFAULT 0 COMMENT '状态: 0未抽取 1已抽取 2已删除',
    `drawer_id` VARCHAR(32) COMMENT '抽取者ID',
    `draw_time` DATETIME COMMENT '抽取时间',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX `idx_school_gender_state` (`school_id`, `gender`, `state`),
    INDEX `idx_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='盲盒';

-- 七日情侣表
CREATE TABLE IF NOT EXISTS `bbs_seven_day_couple` (
    `id` VARCHAR(32) PRIMARY KEY,
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `partner_id` VARCHAR(32) COMMENT '配对对象ID',
    `state` TINYINT DEFAULT 0 COMMENT '状态: 0待配对 1已配对 2已结束',
    `start_time` DATETIME COMMENT '开始时间',
    `end_time` DATETIME COMMENT '结束时间(7天后)',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY `uk_seven_day_user` (`user_id`),
    INDEX `idx_school_state` (`school_id`, `state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='七日情侣';

-- 组局表
CREATE TABLE IF NOT EXISTS `bbs_party` (
    `id` VARCHAR(32) PRIMARY KEY,
    `user_id` VARCHAR(32) NOT NULL COMMENT '发起者ID',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `title` VARCHAR(128) NOT NULL COMMENT '组局标题',
    `description` TEXT COMMENT '描述',
    `kind` VARCHAR(32) COMMENT '分类',
    `location` VARCHAR(256) COMMENT '地点',
    `max_count` INT DEFAULT 10 COMMENT '最大人数',
    `current_count` INT DEFAULT 1 COMMENT '当前人数',
    `state` TINYINT DEFAULT 0 COMMENT '状态: 0进行中 1已结束 2已取消',
    `meeting_time` DATETIME COMMENT '集合时间',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX `idx_school_kind_state` (`school_id`, `kind`, `state`),
    INDEX `idx_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='组局';

-- 组局参与记录表
CREATE TABLE IF NOT EXISTS `bbs_party_join` (
    `id` BIGINT PRIMARY KEY AUTO_INCREMENT,
    `party_id` VARCHAR(32) NOT NULL COMMENT '组局ID',
    `user_id` VARCHAR(32) NOT NULL COMMENT '参与者ID',
    `state` TINYINT DEFAULT 1 COMMENT '状态: 1已加入 2已退出',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY `uk_party_join` (`party_id`, `user_id`),
    INDEX `idx_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='组局参与记录';

-- ============================================
-- I18N-001: 核心业务表增加多语言字段
-- name_en / name_zh_tw / name_ja
-- ============================================

-- 学校表多语言
ALTER TABLE `bbs_school` ADD COLUMN IF NOT EXISTS `school_name_en` VARCHAR(128) DEFAULT NULL COMMENT '学校名称(英文)' AFTER `schoolName`;
ALTER TABLE `bbs_school` ADD COLUMN IF NOT EXISTS `school_name_zh_tw` VARCHAR(128) DEFAULT NULL COMMENT '学校名称(繁体)' AFTER `school_name_en`;
ALTER TABLE `bbs_school` ADD COLUMN IF NOT EXISTS `school_name_ja` VARCHAR(128) DEFAULT NULL COMMENT '学校名称(日文)' AFTER `school_name_zh_tw`;

-- 板块表多语言
ALTER TABLE `bbs_plate` ADD COLUMN IF NOT EXISTS `plate_name_en` VARCHAR(128) DEFAULT NULL COMMENT '板块名称(英文)' AFTER `plateName`;
ALTER TABLE `bbs_plate` ADD COLUMN IF NOT EXISTS `plate_name_zh_tw` VARCHAR(128) DEFAULT NULL COMMENT '板块名称(繁体)' AFTER `plate_name_en`;
ALTER TABLE `bbs_plate` ADD COLUMN IF NOT EXISTS `plate_name_ja` VARCHAR(128) DEFAULT NULL COMMENT '板块名称(日文)' AFTER `plate_name_zh_tw`;

-- 积分兑换商品表多语言
ALTER TABLE `bbs_exchange_item` ADD COLUMN IF NOT EXISTS `name_en` VARCHAR(128) DEFAULT NULL COMMENT '商品名称(英文)' AFTER `name`;
ALTER TABLE `bbs_exchange_item` ADD COLUMN IF NOT EXISTS `name_zh_tw` VARCHAR(128) DEFAULT NULL COMMENT '商品名称(繁体)' AFTER `name_en`;
ALTER TABLE `bbs_exchange_item` ADD COLUMN IF NOT EXISTS `name_ja` VARCHAR(128) DEFAULT NULL COMMENT '商品名称(日文)' AFTER `name_zh_tw`;
