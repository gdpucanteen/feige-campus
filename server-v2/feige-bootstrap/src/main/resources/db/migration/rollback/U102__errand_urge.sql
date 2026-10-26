-- U102__errand_urge.sql
-- 回滚 V102：撤销催单列与冷却配置列。urge_count/last_urge_at 是触达事实，回滚即丢弃。

ALTER TABLE errand_order
    DROP COLUMN urge_count,
    DROP COLUMN last_urge_at;

ALTER TABLE errand_fulfillment_config
    DROP COLUMN urge_cooldown_minutes;
