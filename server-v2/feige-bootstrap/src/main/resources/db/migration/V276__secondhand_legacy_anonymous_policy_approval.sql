CREATE TABLE secondhand_legacy_policy_approval (
    id               BINARY(16)   NOT NULL,
    tenant_id        BIGINT       NOT NULL,
    policy_revision  BIGINT       NOT NULL,
    requested_by     BINARY(16)   NOT NULL,
    request_reason   VARCHAR(200) NOT NULL,
    request_key_hash CHAR(64)     NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    requested_at     DATETIME(6)  NOT NULL,
    expires_at       DATETIME(6)  NOT NULL,
    state            VARCHAR(16)  NOT NULL COMMENT 'PENDING/APPROVED/REJECTED/EXPIRED',
    decided_by       BINARY(16)  NULL,
    decision_reason  VARCHAR(500) NULL,
    decided_at       DATETIME(6) NULL,
    valid_until      DATETIME(6) NULL,
    version          BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_legacy_policy_approval_scope (tenant_id, policy_revision, state, valid_until),
    KEY idx_legacy_policy_approval_queue (tenant_id, state, requested_at, id),
    UNIQUE KEY uk_legacy_policy_approval_idempotency (tenant_id, requested_by, request_key_hash),
    CONSTRAINT chk_legacy_policy_approval_state CHECK (state IN ('PENDING', 'APPROVED', 'REJECTED', 'EXPIRED')),
    CONSTRAINT chk_legacy_policy_approval_revision CHECK (policy_revision > 0),
    CONSTRAINT chk_legacy_policy_approval_expiry CHECK (expires_at > requested_at),
    CONSTRAINT chk_legacy_policy_approval_decision CHECK (
        (state = 'PENDING' AND decided_by IS NULL AND decided_at IS NULL AND valid_until IS NULL)
        OR (state = 'APPROVED' AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND valid_until IS NOT NULL)
        OR (state IN ('REJECTED', 'EXPIRED') AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND valid_until IS NULL)
    )
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
  COMMENT = 'TENANT_OWNED: four-eyes authorization for legacy anonymous content soft deletion';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_legacy_policy_approval', 'TENANT_OWNED', 'tenant_id', 'requested_by', 0, NULL,
     NULL, NULL, 'commerce', 'V276__secondhand_legacy_anonymous_policy_approval.sql');
