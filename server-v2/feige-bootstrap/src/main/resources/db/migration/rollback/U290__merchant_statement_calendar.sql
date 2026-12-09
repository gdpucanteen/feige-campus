DELETE FROM schema_catalog WHERE table_name IN ('merchant_statement_snapshot', 'merchant_statement_policy');
DROP TABLE IF EXISTS merchant_statement_snapshot;
DROP TABLE IF EXISTS merchant_statement_policy;
