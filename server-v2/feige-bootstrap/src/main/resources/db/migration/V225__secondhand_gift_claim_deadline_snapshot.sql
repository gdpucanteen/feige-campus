-- Freeze the configured claim window on each gift order so later operational changes
-- apply only to newly placed gift claims and cannot retroactively expire existing claims.
ALTER TABLE secondhand_order
    ADD COLUMN gift_claim_deadline_at DATETIME(6) NULL
        COMMENT 'Gift claim deadline snapshotted when the order is created';

UPDATE secondhand_order o
LEFT JOIN secondhand_trade_node_setting s ON s.tenant_id = o.tenant_id
SET o.gift_claim_deadline_at = DATE_ADD(o.created_at,
        INTERVAL COALESCE(s.gift_claim_hours, 48) HOUR)
WHERE o.free_gift = 1;

CREATE INDEX idx_secondhand_gift_deadline_scan
    ON secondhand_order (free_gift, order_state, gift_claim_deadline_at, id);
