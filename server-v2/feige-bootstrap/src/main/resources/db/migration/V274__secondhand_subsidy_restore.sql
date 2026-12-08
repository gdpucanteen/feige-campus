ALTER TABLE secondhand_campaign_subsidy_budget
    ADD COLUMN disbursed_minor BIGINT NOT NULL DEFAULT 0 AFTER redeemed_minor,
    ADD COLUMN pending_restoration_minor BIGINT NOT NULL DEFAULT 0 AFTER disbursed_minor,
    DROP CHECK chk_campaign_subsidy_budget_conserved,
    ADD CONSTRAINT chk_campaign_subsidy_budget_conserved CHECK (
        reserved_minor + redeemed_minor + disbursed_minor + pending_restoration_minor <= allocated_minor
    ),
    ADD CONSTRAINT chk_campaign_subsidy_budget_restoration_nonnegative CHECK (
        disbursed_minor >= 0 AND pending_restoration_minor >= 0
    );

ALTER TABLE secondhand_campaign_subsidy_buyer_usage
    ADD COLUMN disbursed_minor BIGINT NOT NULL DEFAULT 0 AFTER redeemed_minor,
    ADD CONSTRAINT chk_campaign_subsidy_buyer_disbursed_nonnegative CHECK (disbursed_minor >= 0);

ALTER TABLE secondhand_campaign_subsidy_reservation
    ADD COLUMN pending_restoration_minor BIGINT NOT NULL DEFAULT 0 AFTER reversed_minor,
    MODIFY COLUMN state VARCHAR(24) NOT NULL COMMENT 'RESERVED/REDEEMED/SETTLED/RESTORATION_PENDING/RELEASED/REVERSED',
    DROP CHECK chk_campaign_subsidy_reservation_state,
    ADD CONSTRAINT chk_campaign_subsidy_reservation_state CHECK (
        state IN ('RESERVED', 'REDEEMED', 'SETTLED', 'RESTORATION_PENDING', 'RELEASED', 'REVERSED')
    ),
    ADD CONSTRAINT chk_campaign_subsidy_reservation_pending_nonnegative CHECK (
        pending_restoration_minor >= 0 AND pending_restoration_minor <= reversed_minor
    );

ALTER TABLE secondhand_campaign_subsidy_entry
    ADD COLUMN disbursed_after_minor BIGINT NOT NULL DEFAULT 0 AFTER redeemed_after_minor,
    ADD COLUMN pending_restoration_after_minor BIGINT NOT NULL DEFAULT 0 AFTER disbursed_after_minor,
    ADD COLUMN buyer_disbursed_after_minor BIGINT NULL AFTER buyer_redeemed_after_minor,
    DROP CHECK chk_campaign_subsidy_entry_type,
    ADD CONSTRAINT chk_campaign_subsidy_entry_type CHECK (
        entry_type IN ('ALLOCATE', 'RETURN_ALLOCATION', 'CONFIGURE', 'RESERVE', 'RELEASE', 'REDEEM', 'SETTLE',
            'REFUND_PRE_SETTLEMENT', 'REFUND_POST_SETTLEMENT', 'RESTORE_PENDING', 'REFUND_REVERSAL')
    ),
    DROP CHECK chk_campaign_subsidy_entry_nonnegative,
    ADD CONSTRAINT chk_campaign_subsidy_entry_nonnegative CHECK (
        amount_minor >= 0 AND settings_revision >= 0 AND allocated_after_minor >= 0
        AND reserved_after_minor >= 0 AND redeemed_after_minor >= 0 AND disbursed_after_minor >= 0
        AND pending_restoration_after_minor >= 0
        AND reserved_after_minor + redeemed_after_minor + disbursed_after_minor
            + pending_restoration_after_minor <= allocated_after_minor
        AND (buyer_reserved_after_minor IS NULL OR buyer_reserved_after_minor >= 0)
        AND (buyer_redeemed_after_minor IS NULL OR buyer_redeemed_after_minor >= 0)
        AND (buyer_disbursed_after_minor IS NULL OR buyer_disbursed_after_minor >= 0)
    );

CREATE TABLE secondhand_campaign_subsidy_restoration_job (
    id BINARY(16) NOT NULL,
    tenant_id BIGINT NOT NULL,
    campaign_key VARCHAR(32) NOT NULL,
    reservation_id BINARY(16) NOT NULL,
    amount_minor BIGINT NOT NULL,
    business_event_key VARCHAR(192) NOT NULL,
    state VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempts INT NOT NULL DEFAULT 0,
    run_after DATETIME(6) NOT NULL,
    lease_owner VARCHAR(96) NULL,
    lease_until DATETIME(6) NULL,
    last_error_code VARCHAR(96) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    finished_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_campaign_subsidy_restoration_event (tenant_id, business_event_key),
    KEY idx_campaign_subsidy_restoration_due (state, run_after, lease_until, created_at),
    KEY idx_campaign_subsidy_restoration_scope (tenant_id, campaign_key, reservation_id),
    CONSTRAINT chk_campaign_subsidy_restoration_job CHECK (
        tenant_id > 0 AND amount_minor > 0 AND attempts >= 0 AND state IN ('PENDING', 'COMPLETED')
    )
) ENGINE=InnoDB COMMENT='TENANT_OWNED durable transfer of post-settlement refund subsidy back into campaign pool';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_campaign_subsidy_restoration_job', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V274__secondhand_subsidy_restore.sql');
