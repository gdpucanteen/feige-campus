CREATE TABLE errand_approval_commitment (
    approval_id BINARY(16) NOT NULL,
    tenant_id BIGINT NOT NULL,
    order_id BINARY(16) NOT NULL,
    schema_version SMALLINT NOT NULL,
    order_version BIGINT NOT NULL,
    impact_revision CHAR(64) CHARACTER SET ascii NOT NULL,
    decision_json JSON NOT NULL,
    execution_actor BINARY(16) NULL,
    execution_key_hash CHAR(64) CHARACTER SET ascii NULL,
    execution_digest CHAR(64) CHARACTER SET ascii NULL,
    execution_receipt JSON NULL,
    PRIMARY KEY (approval_id),
    KEY idx_errand_commitment_order (tenant_id, order_id),
    UNIQUE KEY uk_errand_execution_key (tenant_id, execution_actor, execution_key_hash)
) ENGINE=InnoDB COMMENT='TENANT_OWNED：申请跑腿强操作时的不可变资金承诺，历史无承诺不回填';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES
('errand_approval_commitment', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'platform', 'V213__errand_approval_commitment.sql');
