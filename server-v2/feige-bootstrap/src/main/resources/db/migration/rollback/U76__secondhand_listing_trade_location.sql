-- Rollback V76：移除二手商品交易地点列。
ALTER TABLE secondhand_listing DROP COLUMN trade_location;
