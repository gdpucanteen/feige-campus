-- Rollback for V8__identity_runtime_facts.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行；撤销清单与锁定状态属运行时事实，
-- 生产不得用本文件回滚（回滚等于让已登出的令牌复活）。
SET FOREIGN_KEY_CHECKS = 0;
DROP TABLE IF EXISTS `mfa_enrollment_ticket`;
DROP TABLE IF EXISTS `sms_verification_code`;
DROP TABLE IF EXISTS `principal_login_state`;
DROP TABLE IF EXISTS `session_family_revocation`;
DROP TABLE IF EXISTS `token_revocation`;
SET FOREIGN_KEY_CHECKS = 1;
