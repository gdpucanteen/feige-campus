-- Rollback V89：移除二手订单待审批退款金额列。
ALTER TABLE secondhand_order DROP COLUMN pending_refund_amount_minor;
