ALTER TABLE feedback_ticket
    DROP KEY ix_feedback_response_deadline,
    DROP COLUMN response_deadline;
