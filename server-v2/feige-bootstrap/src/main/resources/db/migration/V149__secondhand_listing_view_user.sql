-- V149（二手商品浏览用户维度 UV/新用户，2026-11-06）：与内容域 content_view_user（V148）
-- 同构对称。一人一行：(listing_id, account_id) 唯一；首次浏览 INSERT 成功 = 新浏览用户。
-- 总浏览量（PV）仍由 secondhand_listing.view_count 列维护（口径不变）。
CREATE TABLE secondhand_listing_view_user (
    listing_id    BINARY(16)  NOT NULL COMMENT '商品主键',
    tenant_id     BIGINT      NOT NULL,
    account_id    BINARY(16)  NOT NULL COMMENT '浏览者（匿名访客不记）',
    first_view_at DATETIME(6) NOT NULL COMMENT '首次浏览时刻（当日新增观看用户的窗口判据）',
    PRIMARY KEY (listing_id, account_id),
    KEY idx_secondhand_view_user_tenant_first (tenant_id, first_view_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：二手商品独立浏览用户（一人一行，首次浏览固化时刻）';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_listing_view_user', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V149__secondhand_listing_view_user.sql');
