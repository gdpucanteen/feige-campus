ALTER TABLE secondhand_order
    ADD INDEX idx_sh_order_listing_hold (tenant_id, listing_id, id);
