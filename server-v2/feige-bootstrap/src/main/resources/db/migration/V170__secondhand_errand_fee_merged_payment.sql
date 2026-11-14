-- V170: 买家承担跑腿费时，跑腿费与商品款合成一张票收取（owner 2026-11-09 拍板）。
-- 金额进 secondhand_fee_snapshot 而不是另建表：它必须与"这次下单冻结的其余费用"同一条快照、
-- 同一次放款判断里被读到，否则退款/放款会各按各的版本算。
ALTER TABLE secondhand_fee_snapshot
    ADD COLUMN errand_fee_minor BIGINT NOT NULL DEFAULT 0
        COMMENT '跑腿费（分）：买家承担时随商品款一次性收取，属代收不属平台佣金；0=无需跑腿或卖家承担'
        AFTER buyer_total_minor;
