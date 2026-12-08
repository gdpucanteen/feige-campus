ALTER TABLE secondhand_offer
    ADD COLUMN exclusive_reservation BOOLEAN NOT NULL DEFAULT FALSE,
    ADD INDEX idx_sh_offer_exclusive_listing (tenant_id, listing_id, exclusive_reservation, state, expires_at),
    ADD INDEX idx_sh_offer_exclusive_buyer (tenant_id, buyer_id, exclusive_reservation, state, expires_at),
    ADD INDEX idx_sh_offer_exclusive_cancel (tenant_id, listing_id, buyer_id, exclusive_reservation, state, updated_at);
