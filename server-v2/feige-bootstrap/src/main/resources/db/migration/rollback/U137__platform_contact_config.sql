-- Rollback V137：移除平台客服联系方式单行表及其分类登记。
DELETE FROM schema_catalog WHERE created_by_migration = 'V137__platform_contact_config.sql';
DROP TABLE IF EXISTS `platform_contact_config`;
