-- U2: 回滚 V2__add_payconfig_and_balance_tables.sql
-- 回滚: 删除支付配置表、骑手余额流水表
DROP TABLE IF EXISTS `bbs_rider_balance_record`;
DROP TABLE IF EXISTS `pay_config`;
