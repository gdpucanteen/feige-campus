DELETE FROM schema_catalog WHERE created_by_migration = 'V234__agreement_published_revision.sql';
DROP TABLE IF EXISTS agreement_revision;
