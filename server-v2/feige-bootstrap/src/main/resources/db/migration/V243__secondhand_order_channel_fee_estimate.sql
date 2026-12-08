ALTER TABLE secondhand_fee_snapshot
    ADD COLUMN channel_fee_estimate JSON NULL,
    ADD CONSTRAINT chk_sh_fee_snapshot_channel_estimate CHECK (
        channel_fee_estimate IS NULL OR (checkout_channel IS NOT NULL AND checkout_merchant_id IS NOT NULL)
    );
