-- Rollback for V90__media_object_strip_exif.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
-- 回滚后：JooqMediaObjectRepository 的 COLUMNS 投影/insert/rekeyAfterCleanup 重新引用
-- 不存在的 strip_exif 列，媒体受理在真 MySQL 上读写会 1054 Unknown column——
-- 回滚前必须确认没有媒体上传流量在库上。

ALTER TABLE media_object DROP COLUMN strip_exif;
