-- U171：回滚 V171，去掉"合票代收"事实列。
-- 回滚后所有跑腿单回到"独立收款"口径：已按合票代收的单在账面上会重新变成 UNPAID，
-- 因此回滚必须在没有进行中的合票跑腿单时执行（运维步骤见 V2-RELEASE-CHECKLIST）。
ALTER TABLE errand_order
    DROP COLUMN covered_by_source_order;
