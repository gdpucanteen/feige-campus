ALTER TABLE ai_usage_record
    ADD COLUMN last_activity_at DATETIME(6) NULL
        COMMENT 'AI 回合最后活动时间，用于崩溃恢复租约';

UPDATE ai_usage_record
SET last_activity_at = created_at
WHERE last_activity_at IS NULL;

ALTER TABLE ai_usage_record
    MODIFY COLUMN last_activity_at DATETIME(6) NOT NULL;

ALTER TABLE ai_usage_record
    ADD KEY idx_ai_usage_recovery (state, last_activity_at, message_id);
