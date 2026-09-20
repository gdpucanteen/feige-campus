-- Rollback for V25__errand_rider_income_nullable.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
-- 回滚后 NULL 会撞回 NOT NULL 约束（MySQL 1048 Column cannot be null），
-- 非完成态跑腿单重新回到"写不进、读不回"的 P0 状态——即本迁移修复前的样子。
-- 先聚合回 0 再改约束，否则 ALTER 本身会因存量 NULL 失败。

UPDATE errand_order
   SET rider_income_minor = 0
 WHERE rider_income_minor IS NULL;

ALTER TABLE errand_order
    MODIFY COLUMN rider_income_minor BIGINT NOT NULL DEFAULT 0 COMMENT '骑手收益固化金额；0 表示尚未固化';
