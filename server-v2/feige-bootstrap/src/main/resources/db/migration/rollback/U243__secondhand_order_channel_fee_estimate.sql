ALTER TABLE secondhand_fee_snapshot
    DROP CHECK chk_sh_fee_snapshot_channel_estimate,
    DROP COLUMN channel_fee_estimate;
