ALTER TABLE feedback_ticket
    ADD COLUMN response_deadline DATETIME(6) NULL,
    ADD KEY ix_feedback_response_deadline (tenant_id, replied_at, response_deadline);
