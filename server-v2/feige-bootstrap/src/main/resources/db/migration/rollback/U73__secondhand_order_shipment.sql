-- Rollback V73：移除二手订单交付事实两列。
ALTER TABLE secondhand_order DROP COLUMN tracking_no;
ALTER TABLE secondhand_order DROP COLUMN carrier_code;
