-- Rollback for V5__outbox_inbox_jobs.sql
-- 逆序删除本迁移新建的表；数据回滚不适用（账务与审计事实只能反向分录），
-- 因此本文件只在"整库重建/演练环境销毁重跑"场景执行，生产禁止直接跑。
SET FOREIGN_KEY_CHECKS = 0;
DROP TABLE IF EXISTS `event_replay_request`;
DROP TABLE IF EXISTS `job_run_history`;
DROP TABLE IF EXISTS `durable_job`;
DROP TABLE IF EXISTS `dead_letter_event`;
DROP TABLE IF EXISTS `payment_callback_inbox`;
DROP TABLE IF EXISTS `inbox_event`;
DROP TABLE IF EXISTS `outbox_event`;
SET FOREIGN_KEY_CHECKS = 1;
