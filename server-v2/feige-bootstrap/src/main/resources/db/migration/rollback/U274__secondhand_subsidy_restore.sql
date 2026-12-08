-- Refuse rollback after any post-settlement restoration fact has been recorded.
ALTER TABLE secondhand_campaign_subsidy_budget
    ADD CONSTRAINT chk_campaign_subsidy_v274_budget_empty CHECK (
        disbursed_minor = 0 AND pending_restoration_minor = 0
    ) ENFORCED;
ALTER TABLE secondhand_campaign_subsidy_buyer_usage
    ADD CONSTRAINT chk_campaign_subsidy_v274_buyer_empty CHECK (disbursed_minor = 0) ENFORCED;
ALTER TABLE secondhand_campaign_subsidy_reservation
    ADD CONSTRAINT chk_campaign_subsidy_v274_reservation_empty CHECK (
        pending_restoration_minor = 0 AND state IN ('RESERVED', 'REDEEMED', 'RELEASED', 'REVERSED')
    ) ENFORCED;
ALTER TABLE secondhand_campaign_subsidy_entry
    ADD CONSTRAINT chk_campaign_subsidy_v274_entry_empty CHECK (
        disbursed_after_minor = 0 AND pending_restoration_after_minor = 0
        AND entry_type IN ('ALLOCATE', 'RETURN_ALLOCATION', 'CONFIGURE', 'RESERVE', 'RELEASE', 'REDEEM',
            'REFUND_REVERSAL')
    ) ENFORCED;
ALTER TABLE secondhand_campaign_subsidy_restoration_job
    ADD CONSTRAINT chk_campaign_subsidy_v274_jobs_empty CHECK (tenant_id = 0) ENFORCED;

DROP TABLE secondhand_campaign_subsidy_restoration_job;
DELETE FROM schema_catalog
WHERE created_by_migration = 'V274__secondhand_subsidy_restore.sql';

ALTER TABLE secondhand_campaign_subsidy_entry
    DROP CHECK chk_campaign_subsidy_v274_entry_empty,
    DROP CHECK chk_campaign_subsidy_entry_nonnegative,
    DROP CHECK chk_campaign_subsidy_entry_type,
    DROP COLUMN buyer_disbursed_after_minor,
    DROP COLUMN pending_restoration_after_minor,
    DROP COLUMN disbursed_after_minor,
    ADD CONSTRAINT chk_campaign_subsidy_entry_type CHECK (
        entry_type IN ('ALLOCATE', 'RETURN_ALLOCATION', 'CONFIGURE', 'RESERVE', 'RELEASE', 'REDEEM', 'REFUND_REVERSAL')
    ),
    ADD CONSTRAINT chk_campaign_subsidy_entry_nonnegative CHECK (
        amount_minor >= 0 AND settings_revision >= 0 AND allocated_after_minor >= 0
        AND reserved_after_minor >= 0 AND redeemed_after_minor >= 0
        AND reserved_after_minor + redeemed_after_minor <= allocated_after_minor
        AND (buyer_reserved_after_minor IS NULL OR buyer_reserved_after_minor >= 0)
        AND (buyer_redeemed_after_minor IS NULL OR buyer_redeemed_after_minor >= 0)
    );

ALTER TABLE secondhand_campaign_subsidy_reservation
    DROP CHECK chk_campaign_subsidy_v274_reservation_empty,
    DROP CHECK chk_campaign_subsidy_reservation_pending_nonnegative,
    DROP CHECK chk_campaign_subsidy_reservation_state,
    DROP COLUMN pending_restoration_minor,
    MODIFY COLUMN state VARCHAR(16) NOT NULL COMMENT 'RESERVED/REDEEMED/RELEASED/REVERSED',
    ADD CONSTRAINT chk_campaign_subsidy_reservation_state CHECK (
        state IN ('RESERVED', 'REDEEMED', 'RELEASED', 'REVERSED')
    );

ALTER TABLE secondhand_campaign_subsidy_buyer_usage
    DROP CHECK chk_campaign_subsidy_v274_buyer_empty,
    DROP CHECK chk_campaign_subsidy_buyer_disbursed_nonnegative,
    DROP COLUMN disbursed_minor;

ALTER TABLE secondhand_campaign_subsidy_budget
    DROP CHECK chk_campaign_subsidy_v274_budget_empty,
    DROP CHECK chk_campaign_subsidy_budget_restoration_nonnegative,
    DROP CHECK chk_campaign_subsidy_budget_conserved,
    DROP COLUMN pending_restoration_minor,
    DROP COLUMN disbursed_minor,
    ADD CONSTRAINT chk_campaign_subsidy_budget_conserved CHECK (reserved_minor + redeemed_minor <= allocated_minor);
