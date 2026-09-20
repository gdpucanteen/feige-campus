-- Rollback for V23__payment_biz_ref.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
ALTER TABLE payment_order DROP COLUMN biz_type, DROP COLUMN biz_id;
