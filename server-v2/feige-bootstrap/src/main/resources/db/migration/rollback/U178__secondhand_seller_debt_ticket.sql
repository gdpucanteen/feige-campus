-- U178：回滚"欠款台账补仲裁工单号"。

ALTER TABLE secondhand_seller_debt DROP COLUMN refund_ticket_id;
