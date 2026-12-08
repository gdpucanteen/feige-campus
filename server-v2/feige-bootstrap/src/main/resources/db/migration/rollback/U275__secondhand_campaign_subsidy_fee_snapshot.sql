ALTER TABLE secondhand_fee_snapshot
    ADD CONSTRAINT chk_sh_fee_snapshot_v275_empty CHECK (
        subsidy_discount_minor = 0 AND subsidy_campaign_key IS NULL AND subsidy_settings_revision = 0
    ) ENFORCED;

ALTER TABLE secondhand_fee_snapshot
    DROP CHECK chk_sh_fee_snapshot_subsidy_identity,
    DROP CHECK chk_sh_fee_snapshot_subsidy_nonnegative,
    DROP CHECK chk_sh_fee_snapshot_v275_empty,
    DROP COLUMN subsidy_settings_revision,
    DROP COLUMN subsidy_campaign_key,
    DROP COLUMN subsidy_discount_minor;
