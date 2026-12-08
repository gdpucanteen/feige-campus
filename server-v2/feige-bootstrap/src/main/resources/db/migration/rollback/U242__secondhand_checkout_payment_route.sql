ALTER TABLE secondhand_fee_snapshot
    DROP CHECK chk_sh_fee_snapshot_checkout_route,
    DROP COLUMN checkout_merchant_id,
    DROP COLUMN checkout_channel;
