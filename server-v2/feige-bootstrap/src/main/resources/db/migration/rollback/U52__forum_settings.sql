-- Rollback V52：移除论坛设置单行表及其分类登记（论坛执行计划 B5）。
DELETE FROM schema_catalog WHERE created_by_migration = 'V52__forum_settings.sql';
DROP TABLE IF EXISTS `forum_setting`;
