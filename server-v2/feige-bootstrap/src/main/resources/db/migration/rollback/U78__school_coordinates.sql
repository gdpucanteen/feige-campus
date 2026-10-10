-- Rollback for V78__school_coordinates.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
ALTER TABLE school
    DROP COLUMN latitude,
    DROP COLUMN longitude;
