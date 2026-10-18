-- Rollback for V93__content_featured_at.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
-- 回滚后：JooqContentRepository 的 COLUMNS 投影与 hydrate 读路径引用不存在的
-- featured_at 列，真 MySQL 上会 1054 Unknown column。
-- 回滚前必须确认没有管理端加精/取消精华流量在库上。

ALTER TABLE content DROP COLUMN featured_at;
