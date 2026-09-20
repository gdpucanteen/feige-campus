-- Rollback for V26__secondhand_pending_refund_ticket.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行：删列即丢弃在途标记，聚合读回 NULL = "当前无在途退款命令"，
-- 而写侧会撞 1054 Unknown column（该列自 V26 起是聚合投影的一部分）——即本迁移之前的状态：
-- 同一笔在途退款可以被换一个工单号反复审核、反复投退款命令（P0-F）。

ALTER TABLE secondhand_order DROP COLUMN pending_refund_ticket;
