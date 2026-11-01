-- =====================================================================================
-- V132 活动付费出票：报名行增加支付事实与锁座截止
--
-- 口径：
--   * 付费活动报名采用「先锁座、后支付确认」：报名成功即占一个座位
--     （state=PENDING_PAYMENT 计入 signed_up_count），支付回调把状态推进到 SIGNED_UP；
--     超时未支付由清扫器释放座位并落 EXPIRED（票款未付，不存在退款）。
--   * 锁座截止 hold_expires_at 在报名时写入（默认 30 分钟），创建支付意图后改写为
--     支付订单的 expires_at，保证「座位释放时刻不早于支付单关闭时刻」。
--   * payment_order_id 是支付事实的回链：支付成功事件按它复核金额与归属；
--     取消已支付报名时按它发起原路退款。唯一键保证一笔支付只喂一张报名。
--   * 免费活动的三列恒为 NULL，与 V94 行为逐字一致。
-- =====================================================================================

ALTER TABLE activity_signup
    ADD COLUMN payment_order_id BINARY(16)  NULL COMMENT '支付订单 ID；付费活动有值，免费活动为 NULL'
        AFTER state,
    ADD COLUMN paid_at          DATETIME(6) NULL COMMENT '支付确认时刻（UTC）；仅支付成功的报名有值'
        AFTER payment_order_id,
    ADD COLUMN hold_expires_at  DATETIME(6) NULL COMMENT '锁座截止（UTC）；PENDING_PAYMENT 超时后释座'
        AFTER paid_at,
    ADD UNIQUE KEY uk_signup_payment (payment_order_id),
    ADD KEY idx_signup_hold (state, hold_expires_at, id);
