-- 回滚会移除校级跑腿策略及其 append-only 审计。执行前应导出审计事实，并确认应用已停止读取新列/表。
DELETE FROM schema_catalog WHERE table_name IN ('errand_school_policy_audit', 'errand_school_policy');
DROP TABLE IF EXISTS `errand_school_policy_audit`;
DROP TABLE IF EXISTS `errand_school_policy`;
