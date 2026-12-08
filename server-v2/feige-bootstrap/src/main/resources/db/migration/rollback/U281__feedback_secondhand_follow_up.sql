DROP TEMPORARY TABLE IF EXISTS feedback_follow_up_undo_guard;
CREATE TEMPORARY TABLE feedback_follow_up_undo_guard (
    has_data TINYINT NOT NULL CHECK (has_data = 0)
);
INSERT INTO feedback_follow_up_undo_guard (has_data)
SELECT EXISTS (SELECT 1 FROM feedback_ticket_secondhand_source)
    OR EXISTS (SELECT 1 FROM feedback_ticket_supplement);
DROP TEMPORARY TABLE feedback_follow_up_undo_guard;

DROP TABLE IF EXISTS feedback_ticket_supplement;
DROP TABLE IF EXISTS feedback_ticket_secondhand_source;
ALTER TABLE feedback_ticket DROP INDEX uk_feedback_tenant_id;
DELETE FROM schema_catalog WHERE table_name IN ('feedback_ticket_secondhand_source', 'feedback_ticket_supplement');
