-- Rollback for V84__errand_scan_indexes.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。先删新增的、再恢复被下线的死索引，
-- 使回滚后的索引集合与 V83 时点逐字一致。
ALTER TABLE errand_order
    DROP INDEX idx_errand_awaiting_pay,
    DROP INDEX idx_errand_paid_unaccepted,
    DROP INDEX idx_errand_accepted_before,
    DROP INDEX idx_errand_picked_up_before,
    DROP INDEX idx_errand_settlement,
    DROP INDEX idx_errand_refund_in_flight,
    ADD INDEX idx_errand_deadline (accept_deadline_at);
