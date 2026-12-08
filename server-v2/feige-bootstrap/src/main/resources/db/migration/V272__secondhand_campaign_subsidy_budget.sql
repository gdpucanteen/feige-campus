CREATE TABLE secondhand_campaign_subsidy_budget (
    tenant_id BIGINT NOT NULL,
    campaign_key VARCHAR(32) NOT NULL,
    settings_revision BIGINT NOT NULL,
    allocated_minor BIGINT NOT NULL,
    reserved_minor BIGINT NOT NULL DEFAULT 0,
    redeemed_minor BIGINT NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, campaign_key),
    CONSTRAINT chk_campaign_subsidy_budget_nonnegative CHECK (
        settings_revision >= 0 AND allocated_minor >= 0 AND reserved_minor >= 0
        AND redeemed_minor >= 0 AND version >= 0
    ),
    CONSTRAINT chk_campaign_subsidy_budget_conserved CHECK (reserved_minor + redeemed_minor <= allocated_minor)
) ENGINE=InnoDB COMMENT='TENANT_OWNED locked projection of allocated, reserved and redeemed campaign subsidy';

CREATE TABLE secondhand_campaign_subsidy_buyer_usage (
    tenant_id BIGINT NOT NULL,
    campaign_key VARCHAR(32) NOT NULL,
    buyer_id BINARY(16) NOT NULL,
    reserved_minor BIGINT NOT NULL DEFAULT 0,
    redeemed_minor BIGINT NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, campaign_key, buyer_id),
    CONSTRAINT chk_campaign_subsidy_buyer_usage_nonnegative CHECK (
        reserved_minor >= 0 AND redeemed_minor >= 0 AND version >= 0
    )
) ENGINE=InnoDB COMMENT='TENANT_OWNED locked per-buyer campaign subsidy usage projection';

CREATE TABLE secondhand_campaign_subsidy_reservation (
    id BINARY(16) NOT NULL,
    tenant_id BIGINT NOT NULL,
    campaign_key VARCHAR(32) NOT NULL,
    order_id BINARY(16) NOT NULL,
    buyer_id BINARY(16) NOT NULL,
    settings_revision BIGINT NOT NULL,
    amount_minor BIGINT NOT NULL,
    reversed_minor BIGINT NOT NULL DEFAULT 0,
    state VARCHAR(16) NOT NULL COMMENT 'RESERVED/REDEEMED/RELEASED/REVERSED',
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_campaign_subsidy_order (tenant_id, order_id),
    KEY idx_campaign_subsidy_reservation_scope (tenant_id, campaign_key, buyer_id, state),
    CONSTRAINT chk_campaign_subsidy_reservation_state CHECK (
        state IN ('RESERVED', 'REDEEMED', 'RELEASED', 'REVERSED')
    ),
    CONSTRAINT chk_campaign_subsidy_reservation_amount CHECK (
        settings_revision >= 0 AND amount_minor > 0 AND reversed_minor >= 0
        AND reversed_minor <= amount_minor AND version >= 0
    )
) ENGINE=InnoDB COMMENT='TENANT_OWNED one campaign subsidy reservation per order';

CREATE TABLE secondhand_campaign_subsidy_entry (
    id BINARY(16) NOT NULL,
    tenant_id BIGINT NOT NULL,
    campaign_key VARCHAR(32) NOT NULL,
    reservation_id BINARY(16) NULL,
    order_id BINARY(16) NULL,
    buyer_id BINARY(16) NULL,
    entry_type VARCHAR(24) NOT NULL COMMENT 'ALLOCATE/RETURN_ALLOCATION/CONFIGURE/RESERVE/RELEASE/REDEEM/REFUND_REVERSAL',
    amount_minor BIGINT NOT NULL DEFAULT 0,
    business_event_key VARCHAR(192) NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    settings_revision BIGINT NOT NULL,
    allocated_after_minor BIGINT NOT NULL,
    reserved_after_minor BIGINT NOT NULL,
    redeemed_after_minor BIGINT NOT NULL,
    buyer_reserved_after_minor BIGINT NULL,
    buyer_redeemed_after_minor BIGINT NULL,
    occurred_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_campaign_subsidy_event (tenant_id, business_event_key),
    KEY idx_campaign_subsidy_entry_order (tenant_id, order_id, occurred_at),
    KEY idx_campaign_subsidy_entry_campaign (tenant_id, campaign_key, occurred_at),
    CONSTRAINT chk_campaign_subsidy_entry_type CHECK (
        entry_type IN ('ALLOCATE', 'RETURN_ALLOCATION', 'CONFIGURE', 'RESERVE', 'RELEASE', 'REDEEM', 'REFUND_REVERSAL')
    ),
    CONSTRAINT chk_campaign_subsidy_entry_nonnegative CHECK (
        amount_minor >= 0 AND settings_revision >= 0 AND allocated_after_minor >= 0
        AND reserved_after_minor >= 0 AND redeemed_after_minor >= 0
        AND reserved_after_minor + redeemed_after_minor <= allocated_after_minor
        AND (buyer_reserved_after_minor IS NULL OR buyer_reserved_after_minor >= 0)
        AND (buyer_redeemed_after_minor IS NULL OR buyer_redeemed_after_minor >= 0)
    )
) ENGINE=InnoDB COMMENT='TENANT_OWNED append-only campaign subsidy event ledger';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_campaign_subsidy_budget', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V272__secondhand_campaign_subsidy_budget.sql'),
    ('secondhand_campaign_subsidy_buyer_usage', 'TENANT_OWNED', 'tenant_id', 'buyer_id', 0, NULL,
     NULL, NULL, 'commerce', 'V272__secondhand_campaign_subsidy_budget.sql'),
    ('secondhand_campaign_subsidy_reservation', 'TENANT_OWNED', 'tenant_id', 'buyer_id', 0, NULL,
     NULL, NULL, 'commerce', 'V272__secondhand_campaign_subsidy_budget.sql'),
    ('secondhand_campaign_subsidy_entry', 'TENANT_OWNED', 'tenant_id', 'buyer_id', 1, NULL,
     NULL, NULL, 'commerce', 'V272__secondhand_campaign_subsidy_budget.sql');
