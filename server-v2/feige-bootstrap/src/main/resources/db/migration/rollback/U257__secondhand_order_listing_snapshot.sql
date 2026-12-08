CREATE TEMPORARY TABLE sh_listing_snapshot_undo_guard (
    has_evidence TINYINT NOT NULL CHECK (has_evidence = 0)
);
INSERT INTO sh_listing_snapshot_undo_guard (has_evidence)
    SELECT EXISTS(SELECT 1 FROM secondhand_order_listing_snapshot);
DROP TEMPORARY TABLE sh_listing_snapshot_undo_guard;

DROP TABLE IF EXISTS secondhand_order_listing_snapshot_image;
DROP TABLE IF EXISTS secondhand_order_listing_snapshot;
ALTER TABLE secondhand_order DROP INDEX uk_sh_order_tenant_id;
DELETE FROM schema_catalog
WHERE table_name IN ('secondhand_order_listing_snapshot', 'secondhand_order_listing_snapshot_image');
