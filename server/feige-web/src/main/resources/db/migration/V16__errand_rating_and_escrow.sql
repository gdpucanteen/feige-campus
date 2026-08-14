-- =====================================================
-- V16: 跑腿评价表 + 二手担保交易字段
-- T3.5修复: 原 feige-service V2 与 feige-web V2 版本号冲突
--   (两个模块 classpath:db/migration 均有 V2，Flyway 报错)
--   重命名为 V16，消除双 V2 冲突
-- 对应Bug: BUG-P2-24(跑腿评价系统) + BUG-P1-13(二手担保交易)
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
-- V1 已创建 escrow_state 列，此处保留 ALTER 以兼容存量库（IF NOT EXISTS 幂等）
ALTER TABLE `bbs_second_hand_order`
ADD COLUMN IF NOT EXISTS `escrow_state` int DEFAULT 0 COMMENT '担保交易状态: 0=待确认, 1=已确认(打款), 2=已退款';
