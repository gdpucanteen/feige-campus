-- =====================================================================================
-- V166 撮合/托管成交确认：补"卖家确认收款"一侧的时间事实
--
-- 背景：secondhand_order 已经是"订单/支付/发货/担保/结算五个事实分离"的设计（V1 基线），
-- 买家侧已有 received_at（确认收货）与 auto_receive_at（超时自动确认），
-- 但"卖家确认收款"这一侧的两个时间点没有落点，导致 commerce.trade.confirmMode 的
-- 双方确认档（默认）与 sellerAutoConfirmHours 无法落地。
--
-- 设计口径：
--   * 只加两列，不改既有列语义，历史行默认 NULL（等价于"尚未确认"）；
--   * 买家侧复用 received_at / auto_receive_at，不重复造列；
--   * settle_state 复用既有 settlement_state（NOT_SETTLED/SETTLEMENT_REQUESTED/SETTLED/FAILED），
--     不再新增同义列；
--   * 到期扫描仍然按"当前等待方"推进：等买家走 auto_receive_at，等卖家走 auto_seller_confirm_at。
-- =====================================================================================

ALTER TABLE secondhand_order
    ADD COLUMN seller_confirmed_at    DATETIME(6) NULL
        COMMENT '卖家确认收款时刻（confirmMode=0 与 2 的完结点之一）',
    ADD COLUMN auto_seller_confirm_at DATETIME(6) NULL
        COMMENT '卖家自动确认收款时间点（sellerAutoConfirmHours=0 时为 NULL，由 worker 判定）',
    ADD KEY idx_sh_order_seller_auto (auto_seller_confirm_at);
