-- Rollback for V94__activity_signup.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。先摘登记行再删表，避免目录里的孤儿行。
-- 计数列一并撤回：留着它会与已删的报名事实表脱节，成为永远不增不减的死列。
DELETE FROM schema_catalog WHERE table_name = 'activity_signup';
DROP TABLE IF EXISTS `activity_signup`;
ALTER TABLE activity DROP COLUMN signed_up_count;
