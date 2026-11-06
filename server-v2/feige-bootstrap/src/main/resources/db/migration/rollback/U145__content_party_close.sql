-- Rollback V145：移除组局关闭事实列与索引。
ALTER TABLE content_party DROP INDEX idx_party_closed;
ALTER TABLE content_party DROP COLUMN closed_at;
