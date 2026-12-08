CREATE TEMPORARY TABLE sh_handoff_undo_guard (
    has_evidence TINYINT NOT NULL CHECK (has_evidence = 0)
);
INSERT INTO sh_handoff_undo_guard (has_evidence)
SELECT EXISTS(SELECT 1 FROM secondhand_handoff WHERE verified_at IS NOT NULL);
DROP TEMPORARY TABLE sh_handoff_undo_guard;

DELETE FROM schema_catalog WHERE table_name = 'secondhand_handoff';
DROP TABLE IF EXISTS secondhand_handoff;
