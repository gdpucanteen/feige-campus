CREATE TEMPORARY TABLE secondhand_complaint_policy_undo_guard (
    has_policy BOOLEAN NOT NULL CHECK (has_policy = FALSE)
);
INSERT INTO secondhand_complaint_policy_undo_guard (has_policy)
SELECT EXISTS(SELECT 1 FROM secondhand_channel_complaint_policy);
DROP TEMPORARY TABLE secondhand_complaint_policy_undo_guard;

CREATE TEMPORARY TABLE secondhand_complaint_deadline_undo_guard (
    has_unassigned_deadline BOOLEAN NOT NULL CHECK (has_unassigned_deadline = FALSE)
);
INSERT INTO secondhand_complaint_deadline_undo_guard (has_unassigned_deadline)
SELECT EXISTS(SELECT 1 FROM secondhand_channel_complaint
              WHERE assignee_id IS NULL AND response_due_at IS NOT NULL);
DROP TEMPORARY TABLE secondhand_complaint_deadline_undo_guard;

ALTER TABLE secondhand_channel_complaint
    DROP CHECK ck_sh_complaint_assignment,
    ADD CONSTRAINT ck_sh_complaint_assignment CHECK ((assignee_id IS NULL) = (response_due_at IS NULL));

DELETE FROM schema_catalog WHERE table_name = 'secondhand_channel_complaint_policy';
DROP TABLE IF EXISTS secondhand_channel_complaint_policy;
