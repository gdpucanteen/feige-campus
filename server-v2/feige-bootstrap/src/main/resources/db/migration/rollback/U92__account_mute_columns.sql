-- Rollback for V92__account_mute_columns.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
-- 回滚后：JooqAccountRepository 的 COLUMNS 投影与 AuthorSnapshot 读路径引用不存在的
-- muted_until/mute_reason 列，真 MySQL 上会 1054 Unknown column。
-- 回滚前必须确认没有管理端禁言/解禁流量在库上。

ALTER TABLE account DROP INDEX idx_account_muted_until;
ALTER TABLE account DROP COLUMN mute_reason;
ALTER TABLE account DROP COLUMN muted_until;
