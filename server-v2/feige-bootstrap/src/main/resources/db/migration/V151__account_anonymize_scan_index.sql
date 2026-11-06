-- CP-03 匿名化扫描索引（执行报告迁移提案落地，编号顺延至 V151）：
-- AccountAnonymizationWorker 每小时按 (status='DELETED', retention_until <= now) 扫描到期墓碑，
-- 无索引时退化为 account 全表扫（小时级 job × 大表 = 常态负载）。复合键覆盖扫描谓词。
ALTER TABLE account
    ADD KEY idx_account_anonymize (status, retention_until);
