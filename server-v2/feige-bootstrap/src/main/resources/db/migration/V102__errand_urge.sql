-- V102__errand_urge.sql
-- P1 催单（对标美团催单的校园口径）：
--   * errand_order 加 urge_count / last_urge_at：发单人可对履约中（ACCEPTED/PICKED_UP）订单催单，
--     冷却窗（默认 30 分钟，配置中心 urge_cooldown_minutes 可调）内原子拒绝（CAS 条件 UPDATE）；
--   * 首次催单发站内通知（errand.order.urged，按通知器 dedupe 语义每单每骑手一条），
--     后续催单靠订单行内"已催 N 次"标记传达，不做通知轰炸；
--   * 催单纯触达：不改变任何状态机/资金行为。

ALTER TABLE errand_order
    ADD COLUMN urge_count INT NOT NULL DEFAULT 0 COMMENT '发单人催单次数',
    ADD COLUMN last_urge_at DATETIME(6) NULL COMMENT '最近一次催单时刻（UTC）；冷却裁决用';

ALTER TABLE errand_fulfillment_config
    ADD COLUMN urge_cooldown_minutes INT NOT NULL DEFAULT 30 COMMENT '催单冷却窗（分钟）；0 = 禁用催单';

ALTER TABLE errand_fulfillment_config
    ALTER COLUMN urge_cooldown_minutes DROP DEFAULT;
