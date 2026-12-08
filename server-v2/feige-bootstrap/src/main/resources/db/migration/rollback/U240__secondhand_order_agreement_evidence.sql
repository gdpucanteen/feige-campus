DELETE FROM schema_catalog WHERE table_name = 'secondhand_order_agreement';
DROP TABLE IF EXISTS secondhand_order_agreement;
ALTER TABLE secondhand_order DROP INDEX uk_secondhand_order_terms_owner;
