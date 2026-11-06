-- Rollback V149：移除二手商品独立浏览用户表。
DROP TABLE IF EXISTS `secondhand_listing_view_user`;

DELETE FROM schema_catalog WHERE table_name = 'secondhand_listing_view_user';
