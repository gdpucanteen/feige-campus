-- Preserve the first-sale evidence and the observation eligibility of new listings.
ALTER TABLE secondhand_listing
    ADD CONSTRAINT chk_listing_first_sale_undo_empty CHECK (first_sale_observed = FALSE) ENFORCED;
ALTER TABLE secondhand_listing
    DROP CHECK chk_listing_first_sale_undo_empty,
    DROP CHECK chk_listing_first_public_sale,
    DROP INDEX idx_listing_first_public_sale,
    DROP COLUMN first_on_sale_price_minor,
    DROP COLUMN first_on_sale_at,
    DROP COLUMN first_sale_observed;
