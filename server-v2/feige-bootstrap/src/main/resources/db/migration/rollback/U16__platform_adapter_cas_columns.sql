-- Rollback for V16__platform_adapter_cas_columns.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行：删列后对应端口的 CAS 与判重契约失去载体，
-- 并发回调处置 / 重建游标推进 / 升级链 / 重复送审与重复举报会退回静默失真。
-- 顺序：先删依赖生成列的唯一键，再删生成列本身（MySQL 不允许直接删除被索引引用的生成列）。

ALTER TABLE content_report DROP KEY uk_content_report_dedup;

ALTER TABLE moderation_queue_item DROP KEY uk_moderation_open;
ALTER TABLE moderation_queue_item DROP COLUMN open_dedup_key;
ALTER TABLE moderation_queue_item DROP COLUMN escalation_depth;

ALTER TABLE search_index_build_run DROP COLUMN version;

ALTER TABLE payment_callback_inbox DROP COLUMN version;
