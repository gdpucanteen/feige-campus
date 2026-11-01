-- U127 回滚：移除二手退款否决留痕两列（V127）。
ALTER TABLE secondhand_order
    DROP COLUMN refund_reject_reason,
    DROP COLUMN refund_rejected_at;
