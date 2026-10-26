-- Rollback V111：移除通知渠道配置表、其 schema_catalog 登记与 notification.route 列。
-- 种子数据随表一并删除（V111 播种的 6 个 kind 默认行）。

DELETE FROM schema_catalog WHERE created_by_migration = 'V111__notification_channel_config.sql';
ALTER TABLE notification DROP COLUMN route;
DROP TABLE IF EXISTS `notification_channel_config`;
