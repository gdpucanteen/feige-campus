-- Rollback V82：移除本地敏感词库表及其数据分类登记。
DROP TABLE IF EXISTS `sensitive_word`;
DELETE FROM schema_catalog WHERE created_by_migration = 'V82__sensitive_word.sql';
