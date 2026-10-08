-- V66: 二手商品"想要"事实表（契约 GET/POST/DELETE /secondhand/listings/{id}/want）。
--
-- 背景：契约的 SecondhandWantState（wanted + wantCount）此前没有服务端事实：想要人数是
-- 商品卡片与详情页的公开信任信号，用反应事实表（content_reaction）承载会让二手域的
-- 取消语义挂在"撤销表态"上，且跨上下文表污染。本表按 (租户, 商品, 用户) 唯一建模：
-- 重复想要撞唯一键幂等返回，取消想要删行（所以 append_only 必须是 0）。
-- 计数不做读改写：wantCount 由 COUNT(*) 推导（列表页批量 GROUP BY，详情页单查）。

CREATE TABLE secondhand_listing_want (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT       NOT NULL,
    listing_id        BINARY(16)   NOT NULL,
    user_id           BINARY(16)   NOT NULL,
    created_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sh_want (tenant_id, listing_id, user_id),
    KEY idx_sh_want_listing (tenant_id, listing_id),
    KEY idx_sh_want_user (tenant_id, user_id, listing_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

-- schema_catalog 登记：与二手交易事实同分类（想要是交易意图事实，不是社会化表态）。
-- 无密文列，pii_columns 为 NULL（该列语义是"登记的密文列清单"，空串会被当成一个名为空串的列）。
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_listing_want', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V66__secondhand_listing_want.sql');
