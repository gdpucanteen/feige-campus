CREATE TEMPORARY TABLE secondhand_campus_undo_guard (
    has_campuses BOOLEAN NOT NULL CHECK (has_campuses = FALSE)
);
INSERT INTO secondhand_campus_undo_guard (has_campuses)
SELECT EXISTS(SELECT 1 FROM secondhand_campus);
DROP TEMPORARY TABLE IF EXISTS secondhand_campus_undo_guard;

ALTER TABLE secondhand_listing
    DROP FOREIGN KEY fk_sh_listing_campus,
    DROP FOREIGN KEY fk_sh_listing_first_campus,
    DROP CHECK ck_sh_listing_campus_snapshot,
    DROP KEY idx_sh_listing_campus_latest,
    DROP KEY idx_sh_listing_first_campus,
    DROP COLUMN first_on_sale_campus_id,
    DROP COLUMN campus_id;

DROP TABLE IF EXISTS secondhand_campus;
DROP TABLE IF EXISTS secondhand_campus_directory;
DELETE FROM schema_catalog WHERE table_name IN ('secondhand_campus', 'secondhand_campus_directory');
