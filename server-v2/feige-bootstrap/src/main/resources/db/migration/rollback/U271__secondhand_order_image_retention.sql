DELETE FROM schema_catalog
WHERE table_name IN ('secondhand_order_image_retention_settings', 'secondhand_order_image_hold',
                     'secondhand_order_image_hold_audit');

UPDATE schema_catalog SET append_only = 1
WHERE table_name = 'secondhand_order_listing_snapshot_image';

DROP TABLE IF EXISTS secondhand_order_image_hold_audit;
DROP TABLE IF EXISTS secondhand_order_image_hold;
DROP TABLE IF EXISTS secondhand_order_image_retention_settings;

ALTER TABLE secondhand_order_listing_snapshot
    DROP INDEX idx_sh_order_image_release,
    DROP COLUMN images_released_at,
    DROP COLUMN image_release_after;
