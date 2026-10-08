-- Rollback V49：移除评价事实表及其数据分类登记。
DELETE FROM schema_catalog WHERE created_by_migration = 'V49__secondhand_transaction_ratings.sql';
DROP TABLE IF EXISTS `secondhand_transaction_rating`;