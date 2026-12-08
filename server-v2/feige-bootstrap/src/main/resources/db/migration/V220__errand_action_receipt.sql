CREATE TABLE errand_action_receipt (
    tenant_id BIGINT NOT NULL,
    actor_id BINARY(16) NOT NULL,
    key_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    order_id BINARY(16) NOT NULL,
    request_fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    receipt_json JSON NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, actor_id, key_hash),
    KEY idx_errand_action_receipt_order (tenant_id, order_id)
) ENGINE=InnoDB COMMENT='TENANT_OWNED：跑腿处置共用请求键与原回执，与订单和审批消费原子落库';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES
('errand_action_receipt', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL, NULL, NULL, 'commerce', 'V220__errand_action_receipt.sql');
