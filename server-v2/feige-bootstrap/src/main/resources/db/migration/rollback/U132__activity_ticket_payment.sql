-- =====================================================================================
-- V132 回滚：活动付费出票三列与两条索引
-- =====================================================================================

ALTER TABLE activity_signup
    DROP INDEX uk_signup_payment,
    DROP INDEX idx_signup_hold,
    DROP COLUMN payment_order_id,
    DROP COLUMN paid_at,
    DROP COLUMN hold_expires_at;
