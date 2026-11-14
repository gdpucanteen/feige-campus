-- Rollback V160：移除原生页皮肤单行表及其分类登记。
DELETE FROM schema_catalog WHERE created_by_migration = 'V160__page_skin_config.sql';
DROP TABLE IF EXISTS `page_skin_config`;
