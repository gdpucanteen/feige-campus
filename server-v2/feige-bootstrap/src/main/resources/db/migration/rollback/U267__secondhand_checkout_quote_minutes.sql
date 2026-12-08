ALTER TABLE secondhand_trade_node_setting
    DROP CHECK chk_sh_checkout_quote_minutes,
    DROP COLUMN checkout_quote_minutes;
