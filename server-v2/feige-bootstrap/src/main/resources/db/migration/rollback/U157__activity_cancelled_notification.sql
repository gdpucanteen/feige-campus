-- Rollback for V157__activity_cancelled_notification.sql
-- 只回滚本迁移种下的渠道配置行；通知事实表已有数据不在此删除。
DELETE FROM notification_channel_config WHERE kind = 'ACTIVITY_CANCELLED';
