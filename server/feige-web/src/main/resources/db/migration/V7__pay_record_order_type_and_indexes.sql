-- V7: 支付记录添加 orderType 字段 + 二手交易添加唯一约束防重复接单

-- 支付记录表添加 orderType 列，用于存储订单类型(ORDER/SIGNUP/VIP/RECHARGE/SEVEN_DAY/SECONDHAND)
ALTER TABLE bbs_pay_record ADD COLUMN IF NOT EXISTS `orderType` VARCHAR(32) DEFAULT 'ORDER' COMMENT '订单类型: ORDER/SIGNUP/VIP/RECHARGE/SEVEN_DAY/SECONDHAND';

-- 为 orderType 添加索引（支付回调时按 orderNum 查询后需读取 orderType 路由）
-- 已有 orderNum 索引则无需重复创建

-- 二手交易表添加 (publisher_id, order_state) 复合索引，加速"我的订单"查询
CREATE INDEX IF NOT EXISTS idx_secondhand_publisher_state ON bbs_second_hand_order(publisher_id, order_state);

-- 组局参与表添加 (party_id, user_id) 唯一约束，防止并发重复加入
ALTER TABLE bbs_party_join ADD UNIQUE INDEX IF NOT EXISTS uk_party_user (party_id, user_id);
