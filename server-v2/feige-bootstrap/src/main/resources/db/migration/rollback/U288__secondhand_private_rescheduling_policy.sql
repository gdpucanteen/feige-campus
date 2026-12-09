CREATE TEMPORARY TABLE secondhand_private_rescheduling_undo_guard (
    disabled_policy_exists BOOLEAN NOT NULL CHECK (disabled_policy_exists = FALSE)
);
INSERT INTO secondhand_private_rescheduling_undo_guard (disabled_policy_exists)
SELECT EXISTS(SELECT 1 FROM secondhand_meetup_policy WHERE private_rescheduling_allowed = FALSE);
DROP TEMPORARY TABLE secondhand_private_rescheduling_undo_guard;

ALTER TABLE secondhand_meetup_policy DROP COLUMN private_rescheduling_allowed;
