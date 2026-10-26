-- Rollback V107：移除底部导航配置单行表及其分类登记。
DELETE FROM schema_catalog WHERE created_by_migration = 'V107__nav_config.sql';
DROP TABLE IF EXISTS `nav_config`;
