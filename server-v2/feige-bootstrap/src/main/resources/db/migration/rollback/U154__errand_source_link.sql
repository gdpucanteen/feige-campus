-- U154__errand_source_link.sql
-- 回滚 V154：先删索引再删列（顺序与 DDL 依赖一致）。

DROP INDEX idx_errand_source ON errand_order;

ALTER TABLE errand_order
    DROP COLUMN source_counterparty_id,
    DROP COLUMN source_order_id,
    DROP COLUMN source_kind;
