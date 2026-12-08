ALTER TABLE secondhand_listing
    ADD COLUMN sold_offline_at DATETIME(6) NULL,
    ADD CONSTRAINT chk_listing_sold_offline_state CHECK (sold_offline_at IS NULL OR state = 'SOLD');
