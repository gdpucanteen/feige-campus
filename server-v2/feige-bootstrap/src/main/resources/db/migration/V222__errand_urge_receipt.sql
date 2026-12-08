CREATE TABLE errand_urge_receipt (
    tenant_id BIGINT NOT NULL,
    actor_id BINARY(16) NOT NULL,
    key_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    order_id BINARY(16) NOT NULL,
    request_fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    urge_count INT NOT NULL,
    urged_at DATETIME(6) NOT NULL,
    cooldown_until DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, actor_id, key_hash),
    KEY idx_errand_urge_receipt_order (tenant_id, order_id)
) ENGINE=InnoDB COMMENT='TENANT_OWNED: exact original urge command receipt for idempotent replay';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('errand_urge_receipt', 'TENANT_OWNED', 'tenant_id', 'actor_id', 1, NULL,
     NULL, NULL, 'commerce', 'V222__errand_urge_receipt.sql');
