-- =====================================================
-- V16: 跑腿评价表 + 二手担保交易字段
-- T3.5修复: 原 feige-service V2 与 feige-web V2 版本号冲突
--   (两个模块 classpath:db/migration 均有 V2，Flyway 报错)
--   重命名为 V16，消除双 V2 冲突
-- 对应Bug: BUG-P2-24(跑腿评价系统) + BUG-P1-13(二手担保交易)
--
-- 【V38 前置于修复历史语法，已有环境需 flyway:repair 重算 checksum】
-- 原文件使用 MariaDB 专属的 `ADD COLUMN IF NOT EXISTS` 语法，MySQL 8.4 不支持，
-- 全新安装 Flyway 必失败。现原地改写为项目 V32~V37 的 information_schema 探测 +
-- PREPARE/EXECUTE 幂等风格（语义不变）。bbs_second_hand_order 由 V1 基线保证存在。
-- =====================================================

-- 1. 跑腿订单评价表 (BUG-P2-24)
CREATE TABLE IF NOT EXISTS `bbs_errand_rating` (
    `id` varchar(64) NOT NULL COMMENT '主键ID',
    `order_id` varchar(64) NOT NULL COMMENT '订单ID',
    `rater_id` varchar(64) NOT NULL COMMENT '评价人ID(发布者)',
    `ratee_id` varchar(64) NOT NULL COMMENT '被评价人ID(骑手)',
    `school_id` int DEFAULT NULL COMMENT '学校ID',
    `score` int NOT NULL DEFAULT 5 COMMENT '评分: 1-5星',
    `tags` varchar(500) DEFAULT NULL COMMENT '评价标签(JSON数组)',
    `content` text COMMENT '评价内容',
    `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_order_rater` (`order_id`, `rater_id`),
    KEY `idx_ratee_id` (`ratee_id`),
    KEY `idx_school_id` (`school_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='跑腿订单评价表';

-- 2. 二手交易订单表新增担保交易字段 (BUG-P1-13)
-- V1 已创建 escrow_state 列，此处保留 ALTER 以兼容存量库（幂等）
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND COLUMN_NAME = 'escrow_state');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_second_hand_order` ADD COLUMN `escrow_state` int DEFAULT 0 COMMENT ''担保交易状态: 0=待确认, 1=已确认(打款), 2=已退款''',
    'SELECT ''bbs_second_hand_order.escrow_state already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
