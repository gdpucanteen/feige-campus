-- P2-3 页面修订保留策略：最新 200 版 ∪ 180 天；被 page_release 引用的修订永不回收。
-- 表仍是 append-only（无 update/deleted_at）；本迁移只把 schema_catalog 的登记保留期
-- 从"7 年"（2555 天）改成策略实际口径，避免文档/巡检按 7 年误判。
-- 删除实现见 JooqPageTemplateRepository#purgeRevisions + PageRevisionPurgeWorker。
UPDATE schema_catalog
SET retention_days = 180
WHERE table_name = 'page_revision';
