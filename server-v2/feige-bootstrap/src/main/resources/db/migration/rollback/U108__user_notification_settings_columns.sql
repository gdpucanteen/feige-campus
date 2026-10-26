-- U107__user_notification_settings_columns.sql
-- 回滚 V107：撤销用户侧通知设置 5 个总开关列（quiet_start/quiet_end 为 V17 既有列，不动）。

ALTER TABLE notification_preference
    DROP COLUMN comment_enabled,
    DROP COLUMN like_enabled,
    DROP COLUMN message_enabled,
    DROP COLUMN follow_enabled,
    DROP COLUMN announcement_enabled;
