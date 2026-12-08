-- 回滚 V190：保留期登记恢复为 7 年（2555 天）。
UPDATE schema_catalog
SET retention_days = 2555
WHERE table_name = 'page_revision';
