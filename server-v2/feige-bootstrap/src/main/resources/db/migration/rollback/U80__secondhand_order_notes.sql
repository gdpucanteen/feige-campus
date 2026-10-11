-- Rollback V80：移除二手订单交接留言两列。
ALTER TABLE secondhand_order DROP COLUMN ship_note;
ALTER TABLE secondhand_order DROP COLUMN remark;
