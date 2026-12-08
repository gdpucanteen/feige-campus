ALTER TABLE secondhand_fee_snapshot
    ADD COLUMN checkout_channel VARCHAR(20) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN checkout_merchant_id VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    ADD CONSTRAINT chk_sh_fee_snapshot_checkout_route CHECK (
        (checkout_channel IS NULL AND checkout_merchant_id IS NULL)
        OR (checkout_channel IS NOT NULL AND checkout_merchant_id IS NOT NULL
            AND checkout_channel IN ('WECHAT', 'WECHAT_FALLBACK', 'TIANQUE')
            AND CHAR_LENGTH(TRIM(checkout_merchant_id)) > 0)
    );
