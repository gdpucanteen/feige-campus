-- 回滚 V161 活动结算：移除结算时刻列。SETTLED 状态本身为既有契约词表，保留。
ALTER TABLE activity
    DROP COLUMN settled_at;
