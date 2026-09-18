-- Rollback for V11__school_version_column.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行：删列会让学校状态写入失去并发保护。
ALTER TABLE school DROP COLUMN version;
