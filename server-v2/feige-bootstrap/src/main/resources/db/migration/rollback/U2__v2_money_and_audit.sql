-- Rollback for V2__v2_money_and_audit.sql
-- 逆序删除本迁移新建的表；数据回滚不适用（账务与审计事实只能反向分录），
-- 因此本文件只在"整库重建/演练环境销毁重跑"场景执行，生产禁止直接跑。
SET FOREIGN_KEY_CHECKS = 0;
DROP TABLE IF EXISTS `rate_limit_bucket`;
DROP TABLE IF EXISTS `idempotency_record`;
DROP TABLE IF EXISTS `security_event`;
DROP TABLE IF EXISTS `operation_audit`;
DROP TABLE IF EXISTS `entitlement_grant`;
DROP TABLE IF EXISTS `vip_subscription`;
DROP TABLE IF EXISTS `reconciliation_run`;
DROP TABLE IF EXISTS `channel_statement_row`;
DROP TABLE IF EXISTS `compensation_case`;
DROP TABLE IF EXISTS `settlement_record`;
DROP TABLE IF EXISTS `refund_order`;
DROP TABLE IF EXISTS `payment_order`;
DROP TABLE IF EXISTS `wallet_account`;
DROP TABLE IF EXISTS `money_ledger_entry`;
DROP TABLE IF EXISTS `ledger_account`;
SET FOREIGN_KEY_CHECKS = 1;
