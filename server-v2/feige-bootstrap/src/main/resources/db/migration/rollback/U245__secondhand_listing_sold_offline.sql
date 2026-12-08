-- Refuse to discard a seller's offline sale record once written.
ALTER TABLE secondhand_listing
    ADD CONSTRAINT chk_listing_sold_offline_undo_empty CHECK (sold_offline_at IS NULL) ENFORCED;
ALTER TABLE secondhand_listing
    DROP CHECK chk_listing_sold_offline_undo_empty,
    DROP CHECK chk_listing_sold_offline_state,
    DROP COLUMN sold_offline_at;
