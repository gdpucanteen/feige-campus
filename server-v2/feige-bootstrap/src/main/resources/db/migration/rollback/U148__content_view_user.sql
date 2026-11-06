-- Rollback V147：移除内容独立浏览用户表。
DROP TABLE IF EXISTS `content_view_user`;

DELETE FROM schema_catalog WHERE table_name = 'content_view_user';
