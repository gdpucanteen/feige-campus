-- =====================================================================================
-- V89 secondhand_order.pending_refund_amount_minor：把"买家申请退多少"从调用方临时参数
-- 变成聚合里的事实，超时自动审批据此退申请额，而不是按毛额全退。
--
-- 缺陷（中等问题）：买家申请退 30%，卖家不响应，REFUND_AUTO_APPROVAL 超时任务此前按
-- order.refundable()（= 担保余额毛额）投 ESCROW_REFUND，等于系统替卖家全额退款。
-- 根因：requestRefund 收到了 RefundTicket.amount() 却只做了校验、没落库；approveRefundTimeout
-- 没有任何地方能取回买家主张的金额，只能退毛额。
--
-- 可空且不回填：NULL = "当前没有待审批的买家退款申请"（未申请 / 已审批在途 / 已回执落地）。
-- 沿用 V26/V80 教训：新列一律 NULLable，不设非空约束，不做编造性回填。
-- 币种与订单一致（AMOUNT_MINOR/CURRENCY 同一行），本列只存分值，不重复存币种。
-- 位置：AFTER pending_refund_ticket，与"退款进度"事实相邻。
-- =====================================================================================

ALTER TABLE secondhand_order
    ADD COLUMN pending_refund_amount_minor BIGINT NULL
        COMMENT '买家申请退款时主张的分值金额；超时自动审批按此额退，NULL=无待审批买家退款申请'
        AFTER pending_refund_ticket;
