-- Rollback V54：移除定时发布的两个事实列与扫描索引。
ALTER TABLE content DROP INDEX idx_content_scheduled_publish;
ALTER TABLE content DROP COLUMN publish_at;
ALTER TABLE content DROP COLUMN scheduled_at;
