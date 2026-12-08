CREATE TEMPORARY TABLE sh_complaint_undo_guard (
    has_complaints TINYINT NOT NULL CHECK (has_complaints = 0)
);
INSERT INTO sh_complaint_undo_guard (has_complaints)
SELECT EXISTS (SELECT 1 FROM secondhand_channel_complaint);
DROP TEMPORARY TABLE sh_complaint_undo_guard;

DELETE FROM schema_catalog WHERE table_name = 'secondhand_channel_complaint';
DROP TABLE IF EXISTS secondhand_channel_complaint;
