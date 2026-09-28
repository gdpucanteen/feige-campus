-- Persist the completed assistant message link for idempotent AI turn replay.
ALTER TABLE ai_usage_record
    ADD COLUMN message_id BINARY(16) NULL COMMENT 'Completed assistant message ID';
