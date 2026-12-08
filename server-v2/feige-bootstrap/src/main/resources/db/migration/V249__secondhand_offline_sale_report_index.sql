ALTER TABLE secondhand_listing
    ADD INDEX idx_listing_offline_sale_report (tenant_id, sold_offline_at);
