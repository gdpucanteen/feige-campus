-- Rollback for V21__errand_order_paid_at.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
-- 回滚后：JooqErrandOrderRepository 的 COLUMNS 投影/insert/compareAndSet 重新引用
-- 不存在的列，跑腿单在真 MySQL 上读写全灭（1054 Unknown column）——即本迁移修复前
-- 的 P0 状态，回滚前必须确认没有跑腿单流量在库上。

ALTER TABLE errand_order DROP COLUMN paid_at;
