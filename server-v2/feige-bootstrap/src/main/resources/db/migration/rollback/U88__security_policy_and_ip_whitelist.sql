-- Rollback for V88__security_policy_and_ip_whitelist.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。先摘登记行再删表，避免目录里的孤儿行。
DELETE FROM schema_catalog WHERE table_name IN ('security_policy', 'admin_ip_whitelist');
DROP TABLE IF EXISTS `admin_ip_whitelist`;
DROP TABLE IF EXISTS `security_policy`;
