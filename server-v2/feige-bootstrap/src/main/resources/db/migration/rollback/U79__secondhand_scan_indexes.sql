-- Rollback for V79__secondhand_scan_indexes.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
ALTER TABLE secondhand_order
    DROP INDEX idx_sh_order_awaiting_pay,
    DROP INDEX idx_sh_order_shipped_at,
    DROP INDEX idx_sh_order_paid_not_shipped,
    DROP INDEX idx_sh_order_settlement,
    DROP INDEX idx_sh_order_refund_pending;

ALTER TABLE secondhand_listing
    DROP INDEX idx_listing_showcase,
    MODIFY COLUMN state VARCHAR(24) NOT NULL COMMENT 'DRAFT/ON_SALE/LOCKED/SOLD/REMOVED（SecondhandListing.State 枚举名）';
