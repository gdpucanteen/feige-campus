ALTER TABLE ai_usage_record
    DROP KEY idx_ai_usage_recovery;

ALTER TABLE ai_usage_record
    DROP COLUMN last_activity_at;
