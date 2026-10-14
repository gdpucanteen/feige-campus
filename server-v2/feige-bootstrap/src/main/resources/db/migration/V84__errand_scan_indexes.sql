-- =====================================================================================
-- V84 跑腿订单超时扫描索引（P1-3）：
--
-- 1) CommerceTimeoutDispatcher 每 30s 对跑腿跑一轮 find*Before，而这批扫描谓词**一律不带
--    tenant_id**，既有索引全部用不上（idx_errand_open 的首列就是 tenant_id）⇒ 每轮全是全表扫、
--    随订单量线性劣化。按各谓词逐条补复合索引（下表）。
-- 2) 索引能力**如实声明**，不重复 V79 的过度声明（那条已由 PC 后台审计 P3-2 判为不成立）：
--    本组索引解决的是**过滤**（消除全表扫描）；谓词第二列都是范围条件（`created_at <= ?` 等），
--    其后的 `id` 因此**不承担 ORDER BY id 的排序** ⇒ 游标扫描仍需 filesort。要连 filesort 一起
--    消掉，得把游标改成时间字段（P1-3 修复方向 2，本轮不做）。
-- 3) 顺带下线一个死索引 idx_errand_deadline(accept_deadline_at)：该列自 V4 起已无任何写入方
--    （acceptanceDeadline 由 paid_at + 接单窗口派生），全仓（Java / 配置 / 脚本）零读取方。
--
-- 谓词 → 索引对照（逐条核对，无一条落空）：
--   findAwaitingPaymentBefore    order_state=UNPAID AND created_at<=?
--                                                            → idx_errand_awaiting_pay
--   findPaidUnacceptedBefore     order_state=PAID AND rider_id IS NULL AND paid_at<=?
--                                                            → idx_errand_paid_unaccepted
--   findAcceptedBefore  (P1-15)  order_state=ACCEPTED AND rider_id IS NOT NULL AND accepted_at<=?
--                                                            → idx_errand_accepted_before
--   findPickedUpBefore  (P1-15)  order_state=PICKED_UP AND picked_up_at<=?
--                                                            → idx_errand_picked_up_before
--   findAwaitingConfirmationBefore
--                                order_state=DELIVERED_AWAITING_CONFIRMATION
--                                  AND auto_complete_deadline_at<=?
--                                                            → 已由 idx_errand_auto_complete 覆盖，不重复建
--   findAwaitingSettlementBefore（P1-5 起为 OR 两支，两支各需一个索引供 index merge）
--     放款支 order_state IN(完成态) AND settlement_state<>SETTLED AND completed_at<=?
--                                                            → idx_errand_settlement
--     退款支 order_state=CANCELLED AND payment_state=REFUND_REQUESTED
--              AND pending_refund_ticket IS NOT NULL AND cancelled_at<=?
--                                                            → idx_errand_refund_in_flight
--   findOpenPool（骑手广场，非超时扫描）
--                                tenant_id=? AND order_state=PAID AND rider_id IS NULL
--                                                            → 已由 idx_errand_open 覆盖等值前缀，不重复建
-- =====================================================================================

ALTER TABLE errand_order
    ADD INDEX idx_errand_awaiting_pay (order_state, created_at, id),
    ADD INDEX idx_errand_paid_unaccepted (order_state, rider_id, paid_at, id),
    ADD INDEX idx_errand_accepted_before (order_state, accepted_at, id),
    ADD INDEX idx_errand_picked_up_before (order_state, picked_up_at, id),
    ADD INDEX idx_errand_settlement (order_state, settlement_state, completed_at, id),
    ADD INDEX idx_errand_refund_in_flight (order_state, payment_state, cancelled_at, id),
    DROP INDEX idx_errand_deadline;
