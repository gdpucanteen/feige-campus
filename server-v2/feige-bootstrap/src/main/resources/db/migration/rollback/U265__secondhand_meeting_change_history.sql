CREATE TEMPORARY TABLE sh_meetup_negotiation_undo_guard (
    has_evidence TINYINT NOT NULL CHECK (has_evidence = 0)
);
INSERT INTO sh_meetup_negotiation_undo_guard (has_evidence)
SELECT EXISTS(SELECT 1 FROM secondhand_order_meetup_negotiation)
    OR EXISTS(SELECT 1 FROM secondhand_order_meetup WHERE meeting_revision > 1);
DROP TEMPORARY TABLE sh_meetup_negotiation_undo_guard;

DROP TABLE IF EXISTS secondhand_order_meetup_negotiation;
ALTER TABLE secondhand_order_meetup DROP COLUMN meeting_revision;
DELETE FROM schema_catalog WHERE table_name = 'secondhand_order_meetup_negotiation';
