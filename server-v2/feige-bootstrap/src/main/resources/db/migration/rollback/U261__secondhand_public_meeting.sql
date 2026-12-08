CREATE TEMPORARY TABLE sh_meetup_undo_guard (
    has_evidence TINYINT NOT NULL CHECK (has_evidence = 0)
);
INSERT INTO sh_meetup_undo_guard (has_evidence)
SELECT EXISTS(SELECT 1 FROM secondhand_order_meetup) OR EXISTS(SELECT 1 FROM secondhand_meetup_policy);
DROP TEMPORARY TABLE sh_meetup_undo_guard;

DELETE FROM schema_catalog WHERE table_name IN ('secondhand_order_meetup', 'secondhand_meetup_policy');
DROP TABLE IF EXISTS secondhand_order_meetup;
DROP TABLE IF EXISTS secondhand_meetup_policy;
