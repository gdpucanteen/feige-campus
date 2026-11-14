-- U177：回滚"卖家欠款台账 + 风险准备金设置"。
-- 顺序与 V177 相反：先删目录登记，再删表（目录门禁核对"登记行残留但表已不存在"）。

DELETE FROM schema_catalog
WHERE table_name IN ('secondhand_seller_debt', 'secondhand_risk_reserve_settings');

DROP TABLE IF EXISTS `secondhand_seller_debt`;
DROP TABLE IF EXISTS `secondhand_risk_reserve_settings`;