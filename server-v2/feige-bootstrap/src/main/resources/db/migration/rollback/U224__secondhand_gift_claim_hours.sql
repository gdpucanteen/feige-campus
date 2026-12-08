ALTER TABLE secondhand_order
    DROP INDEX idx_secondhand_gift_claim_scan,
    DROP COLUMN free_gift;

ALTER TABLE secondhand_trade_node_setting
    DROP COLUMN gift_claim_hours;
