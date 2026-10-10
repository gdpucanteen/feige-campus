-- Rollback for V77__withdrawal_admin_queue_index.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
ALTER TABLE settlement_record DROP INDEX idx_settlement_tenant_kind_state;
