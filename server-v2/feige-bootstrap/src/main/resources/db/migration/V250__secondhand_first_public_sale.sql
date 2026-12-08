ALTER TABLE secondhand_listing
    ADD COLUMN first_sale_observed BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN first_on_sale_at DATETIME(6) NULL,
    ADD COLUMN first_on_sale_price_minor BIGINT NULL,
    ADD CONSTRAINT chk_listing_first_public_sale CHECK (
        (first_on_sale_at IS NULL AND first_on_sale_price_minor IS NULL)
        OR (first_sale_observed AND first_on_sale_at IS NOT NULL
            AND first_on_sale_price_minor IS NOT NULL AND first_on_sale_price_minor >= 0)),
    ADD INDEX idx_listing_first_public_sale (tenant_id, first_on_sale_at, first_on_sale_price_minor);
