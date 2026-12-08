CREATE TABLE secondhand_restock_subscription (
    id BINARY(16) NOT NULL,
    tenant_id BIGINT NOT NULL,
    listing_id BINARY(16) NOT NULL,
    subscriber_id BINARY(16) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    next_check_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sh_restock_subscriber (tenant_id, listing_id, subscriber_id),
    KEY idx_sh_restock_due (next_check_at, id)
) ENGINE = InnoDB COMMENT '按校、商品与账号保存一次性恢复在售提醒';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_restock_subscription', 'TENANT_OWNED', 'tenant_id', 'subscriber_id', 0, NULL,
     7, NULL, 'commerce', 'V255__secondhand_restock_subscription.sql');
