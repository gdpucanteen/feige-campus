-- U164：回滚「按重量档位定价 + 谁承担」两张表。
-- 顺序与 V164 相反：先删目录登记，再删表（目录门禁会核对"登记行残留但表已不存在"）。

DELETE FROM schema_catalog
WHERE table_name IN ('errand_secondhand_weight_tier', 'errand_secondhand_pricing_settings');

DROP TABLE IF EXISTS `errand_secondhand_weight_tier`;
DROP TABLE IF EXISTS `errand_secondhand_pricing_settings`;
