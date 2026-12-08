ALTER TABLE secondhand_fee_snapshot
    ADD COLUMN subsidy_discount_minor BIGINT NOT NULL DEFAULT 0 AFTER errand_fee_minor,
    ADD COLUMN subsidy_campaign_key VARCHAR(32) NULL AFTER subsidy_discount_minor,
    ADD COLUMN subsidy_settings_revision BIGINT NOT NULL DEFAULT 0 AFTER subsidy_campaign_key,
    ADD CONSTRAINT chk_sh_fee_snapshot_subsidy_nonnegative CHECK (
        subsidy_discount_minor >= 0 AND subsidy_discount_minor <= seller_net_minor
        AND subsidy_settings_revision >= 0
    ),
    ADD CONSTRAINT chk_sh_fee_snapshot_subsidy_identity CHECK (
        (subsidy_discount_minor = 0 AND subsidy_campaign_key IS NULL AND subsidy_settings_revision = 0)
        OR (subsidy_discount_minor > 0 AND subsidy_campaign_key IS NOT NULL
            AND subsidy_settings_revision > 0)
    );
