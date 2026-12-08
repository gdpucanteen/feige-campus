CREATE TABLE secondhand_buyer_reservation_lock (
    tenant_id BIGINT NOT NULL,
    buyer_id BINARY(16) NOT NULL,
    PRIMARY KEY (tenant_id, buyer_id)
) ENGINE = InnoDB COMMENT '二手库存预占按校与买家串行，无业务状态';

ALTER TABLE secondhand_order
    ADD INDEX idx_sh_order_buyer_pending (tenant_id, buyer_id, order_state),
    ADD INDEX idx_sh_order_buyer_listing (tenant_id, buyer_id, listing_id);

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_buyer_reservation_lock', 'TENANT_OWNED', 'tenant_id', 'buyer_id', 0, NULL,
     NULL, NULL, 'commerce', 'V254__secondhand_buyer_reservation_limit.sql');
