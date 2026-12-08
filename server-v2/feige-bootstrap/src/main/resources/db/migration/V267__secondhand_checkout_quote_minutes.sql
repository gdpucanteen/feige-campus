ALTER TABLE secondhand_trade_node_setting
    ADD COLUMN checkout_quote_minutes SMALLINT UNSIGNED NOT NULL DEFAULT 10,
    ADD CONSTRAINT chk_sh_checkout_quote_minutes CHECK (checkout_quote_minutes BETWEEN 1 AND 60);
