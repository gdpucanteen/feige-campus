-- Rollback for V85__commerce_timeout_failure.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。先摘登记行再删表，避免目录里的孤儿行。
DELETE FROM schema_catalog WHERE table_name = 'commerce_timeout_failure';
DROP TABLE IF EXISTS `commerce_timeout_failure`;
