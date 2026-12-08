-- Preserve the distinction between expiry and a seller or administrator taking down a listing.
ALTER TABLE secondhand_listing
    ADD CONSTRAINT chk_sh_sale_expired_undo_empty CHECK (sale_expired_at IS NULL) ENFORCED;
ALTER TABLE secondhand_listing
    DROP CHECK chk_sh_sale_expired_undo_empty,
    DROP CHECK chk_sh_listing_sale_expired,
    DROP CHECK chk_sh_listing_sale_expiry_warning,
    DROP COLUMN sale_expired_at,
    DROP COLUMN sale_expiry_deadline_at,
    DROP COLUMN sale_expiry_warned_at;
