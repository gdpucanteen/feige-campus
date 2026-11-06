-- 回滚 V150：删业务事件唯一键与回填列。
ALTER TABLE user_points_log DROP KEY uk_points_business_event;
ALTER TABLE user_points_log DROP COLUMN business_event;
