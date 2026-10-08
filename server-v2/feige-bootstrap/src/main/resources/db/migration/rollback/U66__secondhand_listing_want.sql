-- Rollback V66：移除"想要"事实表及其数据分类登记。
DELETE FROM schema_catalog WHERE created_by_migration = 'V66__secondhand_listing_want.sql';
DROP TABLE IF EXISTS `secondhand_listing_want`;
