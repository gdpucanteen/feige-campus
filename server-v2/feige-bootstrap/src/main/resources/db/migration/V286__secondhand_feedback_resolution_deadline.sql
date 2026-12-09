ALTER TABLE feedback_ticket
    ADD COLUMN resolution_deadline DATETIME(6) NULL,
    ADD KEY ix_feedback_resolution_deadline (tenant_id, state, resolution_deadline);
