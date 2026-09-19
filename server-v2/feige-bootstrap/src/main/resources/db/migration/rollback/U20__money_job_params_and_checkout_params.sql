-- Rollback for V20__money_job_params_and_checkout_params.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
-- 回滚后：IMPORT/RECONCILE 任务失去参数载体（worker 对其退避重投直至 FAILED），
-- 充值订单失去收银台参数回读（客户端只能看到支付状态推进，调不起收银台）。

ALTER TABLE durable_job DROP COLUMN params_json;

ALTER TABLE payment_order DROP COLUMN checkout_params;
