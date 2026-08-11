-- U9: 回滚 V9__rider_balance_and_signup_deleted.sql
-- 回滚: 移除 signup 表 deleted 列、rider 余额相关字段
-- 注意: 请根据 V9 实际内容调整

ALTER TABLE `bbs_signupinfo` DROP COLUMN IF EXISTS `deleted`;
