-- 回滚 V166：删除卖家侧两个时间列与对应索引。
-- 只删本迁移新增的对象；历史数据本身不受影响（这两列本就不承载业务事实的副本）。

ALTER TABLE secondhand_order
    DROP KEY idx_sh_order_seller_auto,
    DROP COLUMN auto_seller_confirm_at,
    DROP COLUMN seller_confirmed_at;
