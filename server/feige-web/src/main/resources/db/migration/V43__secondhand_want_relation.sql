-- V43: 二手“我想要”关系事实源
-- 购买意向与收藏是两种独立行为；唯一键保证重复点击/重试不重复计数。
CREATE TABLE IF NOT EXISTS `bbs_secondhand_want` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(雪花)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '意向用户ID',
    `item_id` VARCHAR(32) NOT NULL COMMENT '商品ID(bbs_second_hand_order.id)',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '首次想要时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_secondhand_want_user_item` (`user_id`, `item_id`),
    KEY `idx_secondhand_want_item` (`item_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='二手商品购买意向关系表';
