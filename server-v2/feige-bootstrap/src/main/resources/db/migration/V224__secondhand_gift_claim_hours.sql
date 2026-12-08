-- Gift claim expiry is a separate operational deadline from paid-order payment expiry.
ALTER TABLE secondhand_trade_node_setting
    ADD COLUMN gift_claim_hours SMALLINT NOT NULL DEFAULT 48
        COMMENT 'Free-gift claim expiry in hours; 1..168';

-- The order repository already writes and scans this order-level fact; V1 only had the listing flag.
ALTER TABLE secondhand_order
    ADD COLUMN free_gift TINYINT(1) NOT NULL DEFAULT 0
        COMMENT 'Order is a no-payment free-gift claim';

ALTER TABLE secondhand_order
    ADD INDEX idx_secondhand_gift_claim_scan (free_gift, order_state, created_at, id);

-- Existing zero-priced orders are the legacy free-gift flow. Promotion-funded paid listings are not
-- representable in the current order model and remain a separate accounting follow-up.
UPDATE secondhand_order
SET free_gift = 1
WHERE amount_minor = 0;
