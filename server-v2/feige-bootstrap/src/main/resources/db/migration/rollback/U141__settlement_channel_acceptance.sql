-- U141 回滚：移除出款渠道受理事实列（V141）。
-- 回滚前必须先确认没有 channel_accepted_at 非空的在途结算（PAYOUT_ACCEPTED/STUCK）：
-- 直接回滚会丢失"渠道已受理"这一资金事实，旧逻辑会把冻结额当作可安全解冻。
ALTER TABLE settlement_record
    DROP COLUMN channel_accepted_at,
    DROP COLUMN channel_ref;
