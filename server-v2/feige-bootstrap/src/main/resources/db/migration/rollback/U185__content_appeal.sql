-- Rollback V185：移除内容治理申诉表（W2-I-P1-002 收口的存储事实）。
DROP TABLE IF EXISTS `content_appeal`;
DELETE FROM schema_catalog WHERE table_name = 'content_appeal'
    AND created_by_migration = 'V185__content_appeal.sql';
