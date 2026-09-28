-- Only after AI workers using the message link have been drained.
ALTER TABLE ai_usage_record DROP COLUMN message_id;
