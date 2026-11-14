-- V168（跑腿费收取规则 v2 第 2 步，2026-11-09）：二手商品「谁承担跑腿费」的发布期选择。
--
-- 背景（owner 口径）：发布商品时卖家只选一件事 ——「包邮（我承担）」还是「买家承担」，默认取后台配置的
-- default_fee_bearer。跑腿费金额不在这里存：金额由后台价目表按**呼叫那一刻确认的重量**取，
-- 存进商品里会立刻过期（改价、改重量都会让它变成错的）。
--
-- 为什么单独一张表而不是给 secondhand_listing 加列：
--   商品聚合是 19 个字段的 record，加列要动发布命令、幂等指纹、仓储映射和十几处构造点；
--   而这份数据只有一个读写方（发布写入、下单时读出），且缺行 = "没选过，用后台默认"。
--   侧表让"没有选择"这个状态是**存在**的（缺行），而不是靠 NULL 去猜。
--
-- 幂等：同一商品重复写入（发布重放）会覆盖同一条，不会有第二行。

CREATE TABLE secondhand_listing_errand_bearer (
    listing_id  BINARY(16)  NOT NULL COMMENT '二手商品 ID',
    tenant_id   BIGINT      NOT NULL COMMENT '租户',
    fee_bearer  VARCHAR(16) NOT NULL COMMENT '跑腿费承担方：SELLER（包邮、我承担）/ BUYER（买家承担）',
    created_at  DATETIME(6) NOT NULL COMMENT '首次写入时间（UTC）',
    updated_at  DATETIME(6) NOT NULL COMMENT '最后更新时间（UTC）',
    PRIMARY KEY (listing_id),
    KEY idx_listing_errand_bearer_tenant (tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '二手商品发布时选择的跑腿费承担方';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_listing_errand_bearer', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V168__secondhand_listing_errand_bearer.sql');
