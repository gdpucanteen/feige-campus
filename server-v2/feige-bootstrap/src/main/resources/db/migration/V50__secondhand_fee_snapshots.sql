-- V50: 冻结二手订单创建时的费用事实，结算不得重新读取当前费率。
CREATE TABLE secondhand_fee_snapshot (
    tenant_id               BIGINT       NOT NULL,
    order_id                BINARY(16)   NOT NULL,
    item_minor              BIGINT       NOT NULL,
    buyer_fee_minor         BIGINT       NOT NULL,
    seller_fee_minor        BIGINT       NOT NULL,
    buyer_total_minor       BIGINT       NOT NULL,
    seller_net_minor        BIGINT       NOT NULL,
    platform_revenue_minor  BIGINT       NOT NULL,
    currency                CHAR(3)      NOT NULL DEFAULT 'CNY',
    created_at              DATETIME(6)  NOT NULL,
    PRIMARY KEY (tenant_id, order_id),
    CONSTRAINT chk_sh_fee_snapshot_nonnegative CHECK (
        item_minor >= 0 AND buyer_fee_minor >= 0 AND seller_fee_minor >= 0
        AND buyer_total_minor >= 0 AND seller_net_minor >= 0 AND platform_revenue_minor >= 0
    )
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append_only：二手订单费用快照，结算依据';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_fee_snapshot', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V50__secondhand_fee_snapshots.sql');
