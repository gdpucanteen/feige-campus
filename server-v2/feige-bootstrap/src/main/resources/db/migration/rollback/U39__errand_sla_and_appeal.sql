-- U39__errand_sla_and_appeal.sql (rollback of V39)
-- 前置条件：执行前对 errand_sla_task / errand_risk_appeal 全量备份/导出；停写闸门内执行。
-- 丢的是救援任务队列与申诉台账：SLA 任务是运营处置的工作面（可重建），申诉行是裁决事实
-- （丢了只剩 operation_audit 里 RISK_APPEAL_RESOLVE 的审计行可回溯裁决结论）。
-- 订单行上的 risk_level 不被本回滚改写——申诉表只记录"翻没翻案"的结论，
-- 不回写订单风险列，删除两表不造成任何订单行为不一致。

DELETE FROM schema_catalog WHERE created_by_migration = 'V39__errand_sla_and_appeal.sql';
DROP TABLE IF EXISTS `errand_risk_appeal`;
DROP TABLE IF EXISTS `errand_sla_task`;
