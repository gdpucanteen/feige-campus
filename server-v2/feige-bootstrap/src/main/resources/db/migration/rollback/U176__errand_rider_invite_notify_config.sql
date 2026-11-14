-- U176：删除 V176 种下的邀约通知渠道配置行。
-- 只删自己插的那一行（kind 是主键）；若运维后续已手工改过模板 ID，回滚会连带丢掉那条配置，
-- 这是数据迁移回滚的固有代价，已在 V176 注释里声明"模板 ID 由运维填写"。

DELETE FROM notification_channel_config WHERE kind = 'ERRAND_RIDER_INVITE';
