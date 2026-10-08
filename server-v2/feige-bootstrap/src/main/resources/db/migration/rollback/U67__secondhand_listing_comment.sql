-- Rollback V67：移除商品留言表及其数据分类登记。
DELETE FROM schema_catalog WHERE created_by_migration = 'V67__secondhand_listing_comment.sql';
DROP TABLE IF EXISTS `secondhand_listing_comment`;
