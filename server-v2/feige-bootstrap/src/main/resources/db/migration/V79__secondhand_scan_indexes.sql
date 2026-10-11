-- =====================================================================================
-- V79 二手交易扫描/橱窗索引 + state 列注释校正：
--
-- 1) 超时扫描（CommerceTimeoutDispatcher 每 30s 跑 5 条 find*Before）谓词均不含 tenant_id，
--    既有索引（idx_sh_order_tenant 首列是 tenant_id）用不上 → 每轮全表扫、随订单量放大。
--    按各谓词补复合索引；末列 id 供游标 ORDER BY id 收口。
-- 2) 用户橱窗（GET /users/{id}/listings）按 (tenant_id, seller_id, state) 取 ON_SALE、非匿名、
--    ORDER BY id DESC；既有 idx_listing_seller(seller_id, state) 无 tenant 前缀、无 id 排序 → 回表 + filesort。
-- 3) secondhand_listing.state 注释（V18 起为 DRAFT/ON_SALE/LOCKED/SOLD/REMOVED）仍与代码
--    SecondhandListing.State（ON_SALE/REVIEWING/LOCKED/SOLD/REMOVED）漂移：DRAFT 不存在、漏 REVIEWING。
--    照注释写 SQL/迁移会错，一并校正。
-- =====================================================================================

ALTER TABLE secondhand_order
    ADD INDEX idx_sh_order_awaiting_pay (order_state, created_at, id),
    ADD INDEX idx_sh_order_shipped_at (order_state, shipped_at, id),
    ADD INDEX idx_sh_order_paid_not_shipped (order_state, shipping_state, paid_at, id),
    ADD INDEX idx_sh_order_settlement (settlement_state, completed_at, id),
    ADD INDEX idx_sh_order_refund_pending (payment_state, cancelled_at, id);

ALTER TABLE secondhand_listing
    ADD INDEX idx_listing_showcase (tenant_id, seller_id, state, id),
    MODIFY COLUMN state VARCHAR(24) NOT NULL COMMENT 'ON_SALE/REVIEWING/LOCKED/SOLD/REMOVED（SecondhandListing.State 枚举名）';
