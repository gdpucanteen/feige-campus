-- Rollback for V22__content_submitted_at.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
ALTER TABLE content DROP COLUMN submitted_at;
