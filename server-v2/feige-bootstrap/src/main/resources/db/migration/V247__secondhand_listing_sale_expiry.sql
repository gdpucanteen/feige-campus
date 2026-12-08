ALTER TABLE secondhand_listing
    ADD COLUMN sale_expiry_warned_at DATETIME(6) NULL,
    ADD COLUMN sale_expiry_deadline_at DATETIME(6) NULL,
    ADD COLUMN sale_expired_at DATETIME(6) NULL,
    ADD CONSTRAINT chk_sh_listing_sale_expiry_warning CHECK (
        (sale_expiry_warned_at IS NULL AND sale_expiry_deadline_at IS NULL)
        OR (sale_expiry_warned_at IS NOT NULL AND sale_expiry_deadline_at IS NOT NULL
            AND sale_expiry_deadline_at > sale_expiry_warned_at)),
    ADD CONSTRAINT chk_sh_listing_sale_expired CHECK (sale_expired_at IS NULL OR state = 'REMOVED');
