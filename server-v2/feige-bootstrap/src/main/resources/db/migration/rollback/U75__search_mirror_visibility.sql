-- Rollback for V75__search_mirror_visibility.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
ALTER TABLE search_document_content DROP COLUMN visibility;
