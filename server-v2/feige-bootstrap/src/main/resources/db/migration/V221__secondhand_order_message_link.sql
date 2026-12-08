CREATE TABLE secondhand_order_message_link (
    tenant_id BIGINT NOT NULL,
    order_id BINARY(16) NOT NULL,
    message_id BINARY(16) NOT NULL,
    linked_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, message_id),
    KEY idx_secondhand_order_message_order (tenant_id, order_id, message_id)
) ENGINE=InnoDB COMMENT='TENANT_OWNED append-only attribution of direct messages to a secondhand order';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_order_message_link', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V221__secondhand_order_message_link.sql');
