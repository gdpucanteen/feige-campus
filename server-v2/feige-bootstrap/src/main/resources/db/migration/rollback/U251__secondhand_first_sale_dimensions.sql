ALTER TABLE secondhand_listing
    ADD CONSTRAINT chk_listing_first_sale_dimensions_undo CHECK (
        first_on_sale_category IS NULL AND first_on_sale_trade_mode IS NULL) ENFORCED;
ALTER TABLE secondhand_listing
    DROP CHECK chk_listing_first_sale_dimensions_undo,
    DROP CHECK chk_listing_first_sale_dimensions,
    DROP COLUMN first_on_sale_trade_mode,
    DROP COLUMN first_on_sale_category;
