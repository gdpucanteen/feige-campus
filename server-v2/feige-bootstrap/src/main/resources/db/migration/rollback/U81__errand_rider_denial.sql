-- Rollback V81：移除骑手档案驳回三列。
ALTER TABLE errand_rider_profile DROP COLUMN denied_reason;
ALTER TABLE errand_rider_profile DROP COLUMN denied_by;
ALTER TABLE errand_rider_profile DROP COLUMN denied_at;
