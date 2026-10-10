-- Rollback V70：移除地址簿表、二手订单自取地点列及其数据分类登记。
DROP TABLE IF EXISTS `address_book_entry`;
ALTER TABLE secondhand_order DROP COLUMN pickup_address;
DELETE FROM schema_catalog WHERE created_by_migration = 'V70__address_book_entry.sql';
