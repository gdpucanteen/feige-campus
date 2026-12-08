DELETE FROM schema_catalog WHERE created_by_migration = 'V238__agreement_publication_schedule.sql';
DROP TABLE IF EXISTS agreement_publication_schedule;
