-- 回滚 V151：删匿名化扫描索引。
ALTER TABLE account DROP KEY idx_account_anonymize;
