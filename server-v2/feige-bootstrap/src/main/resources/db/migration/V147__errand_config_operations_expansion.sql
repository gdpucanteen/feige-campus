-- V147__errand_config_operations_expansion.sql
-- 跑腿运营参数进配置中心（2026-11-06 PM 审查）：接单/取货/送达窗口、抽成、违约比例此前写死在装配层，
-- 骑手配额与距离上限只有部署变量，收货码锁定、定位阈值、价值声明上限是代码常量，运营调一个数要发版。
--
-- 两类生效口径：
--   * 下单冻结（同时进 errand_order 快照）：接单/取货/送达窗口、平台抽成、违约扣款。它们决定在途单的
--     期限和钱；若热读，把取货窗口改短会让全部在途单在下一轮扫描被判违约扣款。
--   * 动作时读取（只在配置表）：配额、距离、收货码锁定与重生成冷却、定位阈值、催单次数、价值声明上限。
--
-- 回填值 = 变更前的硬编码口径，存量配置行与存量订单行为不变。
-- 配置表回填后撤默认（与 V100 同纪律：配置值必须由发布链显式给出）；订单表保留默认（与 V37 快照列同纪律）。

ALTER TABLE errand_fulfillment_config
    ADD COLUMN accept_window_minutes INT NOT NULL DEFAULT 120 COMMENT '付款后等待接单时长（分钟，下单冻结）',
    ADD COLUMN pickup_window_minutes INT NOT NULL DEFAULT 120 COMMENT '接单后取货时限（分钟，下单冻结）',
    ADD COLUMN delivery_window_minutes INT NOT NULL DEFAULT 240 COMMENT '取货后送达时限（分钟，下单冻结）',
    ADD COLUMN platform_commission_bps INT NOT NULL DEFAULT 300 COMMENT '平台从跑腿费抽成（万分点，下单冻结）',
    ADD COLUMN rider_default_bps INT NOT NULL DEFAULT 100 COMMENT '骑手违约扣款（万分点，下单冻结）',
    ADD COLUMN rider_default_enabled TINYINT(1) NOT NULL DEFAULT 1 COMMENT '是否扣违约金；关闭时快照比例记 0',
    ADD COLUMN rider_daily_quota INT NOT NULL DEFAULT 20 COMMENT '骑手当日接单配额',
    ADD COLUMN rider_max_distance_meters INT NOT NULL DEFAULT 5000 COMMENT '骑手可接配送距离上限（米）',
    ADD COLUMN receipt_code_lock_minutes INT NOT NULL DEFAULT 30 COMMENT '收货码错误达上限后的锁定时长（分钟）',
    ADD COLUMN receipt_regenerate_cooldown_seconds INT NOT NULL DEFAULT 120 COMMENT '收货码重生成冷却（秒）',
    ADD COLUMN location_stale_minutes INT NOT NULL DEFAULT 3 COMMENT '多久没有新定位标记失联（分钟）',
    ADD COLUMN location_jump_meters INT NOT NULL DEFAULT 150 COMMENT '相邻定位点超过该距离标记跳点（米）',
    ADD COLUMN urge_max_per_order INT NOT NULL DEFAULT 0 COMMENT '每单催单次数上限；0 = 不限',
    ADD COLUMN item_value_ceiling_minor BIGINT NOT NULL DEFAULT 500000 COMMENT '价值声明校级上限（分）；0 = 不设校级上限';

ALTER TABLE errand_fulfillment_config
    ALTER COLUMN accept_window_minutes DROP DEFAULT,
    ALTER COLUMN pickup_window_minutes DROP DEFAULT,
    ALTER COLUMN delivery_window_minutes DROP DEFAULT,
    ALTER COLUMN platform_commission_bps DROP DEFAULT,
    ALTER COLUMN rider_default_bps DROP DEFAULT,
    ALTER COLUMN rider_default_enabled DROP DEFAULT,
    ALTER COLUMN rider_daily_quota DROP DEFAULT,
    ALTER COLUMN rider_max_distance_meters DROP DEFAULT,
    ALTER COLUMN receipt_code_lock_minutes DROP DEFAULT,
    ALTER COLUMN receipt_regenerate_cooldown_seconds DROP DEFAULT,
    ALTER COLUMN location_stale_minutes DROP DEFAULT,
    ALTER COLUMN location_jump_meters DROP DEFAULT,
    ALTER COLUMN urge_max_per_order DROP DEFAULT,
    ALTER COLUMN item_value_ceiling_minor DROP DEFAULT;

ALTER TABLE errand_order
    ADD COLUMN accept_window_minutes INT NOT NULL DEFAULT 120 COMMENT '接单等待时长（快照，分钟）',
    ADD COLUMN pickup_window_minutes INT NOT NULL DEFAULT 120 COMMENT '取货时限（快照，分钟）',
    ADD COLUMN delivery_window_minutes INT NOT NULL DEFAULT 240 COMMENT '送达时限（快照，分钟）',
    ADD COLUMN platform_commission_bps INT NOT NULL DEFAULT 300 COMMENT '平台抽成（快照，万分点）',
    ADD COLUMN rider_default_bps INT NOT NULL DEFAULT 100 COMMENT '骑手违约扣款（快照，万分点；0 = 不扣）';
