-- U27：撤销 errand_order.pending_refund_ticket（与 V27 一对一）
--
-- 只删列，不动数据：该列记录的是"已投未回执的退款命令工单号"，删掉不会丢任何资金事实
-- （钱的位置在 refunded_minor / payment_state / commerce_settlement_command 三处）。
-- 回滚后聚合读不到这一列 ⇒ 在途退款的识别退回 V27 之前的语义，即 P0-F 复现——
-- 因此这条 rollback 只用于"整套退款把门一起回退"的场景，不单独执行。
ALTER TABLE errand_order DROP COLUMN pending_refund_ticket;
