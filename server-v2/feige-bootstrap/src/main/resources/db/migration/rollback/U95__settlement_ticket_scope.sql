-- Rollback for V95__settlement_ticket_scope.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
--
-- 回滚前提：同一 (tenant_id, aggregate_id, kind) 至多一条记录。若库里已有同一订单的
-- 多张退款工单结算行，旧唯一键无法建立——必须先人工归档/合并这些资金事实行，
-- 不能为了回滚成功而静默删除真实的退款结算记录。
ALTER TABLE settlement_record
    DROP INDEX uk_settlement_scope,
    ADD UNIQUE KEY uk_settlement_unique_key (tenant_id, aggregate_id, kind);

ALTER TABLE settlement_record DROP COLUMN unique_suffix;
