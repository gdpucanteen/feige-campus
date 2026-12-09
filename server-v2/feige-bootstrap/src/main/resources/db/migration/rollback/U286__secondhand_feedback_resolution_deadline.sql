ALTER TABLE feedback_ticket
    DROP KEY ix_feedback_resolution_deadline,
    DROP COLUMN resolution_deadline;
