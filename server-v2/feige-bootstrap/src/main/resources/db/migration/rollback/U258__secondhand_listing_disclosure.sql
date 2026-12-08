CREATE TEMPORARY TABLE sh_disclosure_undo_guard (
    has_evidence TINYINT NOT NULL CHECK (has_evidence = 0)
);
INSERT INTO sh_disclosure_undo_guard (has_evidence)
SELECT EXISTS(SELECT 1 FROM secondhand_listing WHERE disclosure_ciphertext IS NOT NULL)
    OR EXISTS(SELECT 1 FROM secondhand_order_listing_snapshot WHERE disclosure_ciphertext IS NOT NULL);
DROP TEMPORARY TABLE sh_disclosure_undo_guard;

ALTER TABLE secondhand_listing DROP COLUMN disclosure_ciphertext;
ALTER TABLE secondhand_order_listing_snapshot DROP COLUMN disclosure_ciphertext;

UPDATE schema_catalog SET pii_columns = 'description_ciphertext'
WHERE table_name IN ('secondhand_listing', 'secondhand_order_listing_snapshot');
