-- U173：回滚"售后冻结天数设置 + 货款冻结核销"。
-- 顺序与 V173 相反：先删目录登记，再删表（目录门禁核对"登记行残留但表已不存在"）。

DELETE FROM schema_catalog
WHERE table_name IN ('secondhand_payout_hold_settings', 'secondhand_payout_hold');

DROP TABLE IF EXISTS `secondhand_payout_hold`;
DROP TABLE IF EXISTS `secondhand_payout_hold_settings`;
