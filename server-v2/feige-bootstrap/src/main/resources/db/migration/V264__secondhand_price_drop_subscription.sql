CREATE TABLE secondhand_price_drop_subscription (
    id BINARY(16) NOT NULL,
    tenant_id BIGINT NOT NULL,
    listing_id BINARY(16) NOT NULL,
    subscriber_id BINARY(16) NOT NULL,
    subscribed_price_minor BIGINT NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    next_check_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sh_price_drop_subscriber (tenant_id, listing_id, subscriber_id),
    KEY idx_sh_price_drop_due (next_check_at, id),
    CONSTRAINT ck_sh_price_drop_subscription CHECK (subscribed_price_minor > 0)
) ENGINE = InnoDB COMMENT '按学校、商品和账号保存一次性降价通知订阅';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES ('secondhand_price_drop_subscription', 'TENANT_OWNED', 'tenant_id', 'subscriber_id', 0, NULL,
        30, NULL, 'commerce', 'V264__secondhand_price_drop_subscription.sql');
