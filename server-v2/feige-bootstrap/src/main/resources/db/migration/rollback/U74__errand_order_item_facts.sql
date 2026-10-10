-- Rollback V74：移除跑腿订单物品事实三列。
ALTER TABLE errand_order DROP COLUMN item_value_minor;
ALTER TABLE errand_order DROP COLUMN item_description;
ALTER TABLE errand_order DROP COLUMN item_type;
