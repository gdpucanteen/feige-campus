-- U147__errand_config_operations_expansion.sql
-- 回滚 V147：撤销跑腿运营参数配置列与订单快照列。回滚后窗口与费率回到代码缺省，
-- 回滚前已按非缺省快照下单的在途单会改按缺省口径判定，回滚前须确认在途单已清空或接受该影响。

ALTER TABLE errand_order
    DROP COLUMN accept_window_minutes,
    DROP COLUMN pickup_window_minutes,
    DROP COLUMN delivery_window_minutes,
    DROP COLUMN platform_commission_bps,
    DROP COLUMN rider_default_bps;

ALTER TABLE errand_fulfillment_config
    DROP COLUMN accept_window_minutes,
    DROP COLUMN pickup_window_minutes,
    DROP COLUMN delivery_window_minutes,
    DROP COLUMN platform_commission_bps,
    DROP COLUMN rider_default_bps,
    DROP COLUMN rider_default_enabled,
    DROP COLUMN rider_daily_quota,
    DROP COLUMN rider_max_distance_meters,
    DROP COLUMN receipt_code_lock_minutes,
    DROP COLUMN receipt_regenerate_cooldown_seconds,
    DROP COLUMN location_stale_minutes,
    DROP COLUMN location_jump_meters,
    DROP COLUMN urge_max_per_order,
    DROP COLUMN item_value_ceiling_minor;
