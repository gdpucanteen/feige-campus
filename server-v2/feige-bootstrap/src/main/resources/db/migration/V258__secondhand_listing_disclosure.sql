ALTER TABLE secondhand_listing ADD COLUMN disclosure_ciphertext MEDIUMBLOB NULL;
ALTER TABLE secondhand_order_listing_snapshot ADD COLUMN disclosure_ciphertext MEDIUMBLOB NULL;

UPDATE schema_catalog SET pii_columns = 'description_ciphertext,disclosure_ciphertext'
WHERE table_name IN ('secondhand_listing', 'secondhand_order_listing_snapshot');
