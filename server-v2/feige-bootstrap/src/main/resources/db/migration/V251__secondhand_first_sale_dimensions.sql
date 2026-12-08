ALTER TABLE secondhand_listing
    ADD COLUMN first_on_sale_category VARCHAR(32) NULL,
    ADD COLUMN first_on_sale_trade_mode VARCHAR(16) NULL,
    ADD CONSTRAINT chk_listing_first_sale_dimensions CHECK (
        (first_on_sale_at IS NOT NULL OR (first_on_sale_category IS NULL AND first_on_sale_trade_mode IS NULL))
        AND (first_on_sale_trade_mode IS NULL OR first_on_sale_trade_mode IN ('F2F', 'EXPRESS', 'EXPRESS_PAID')));
