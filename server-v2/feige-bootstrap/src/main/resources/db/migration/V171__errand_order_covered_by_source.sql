-- V171: 合票代收到账——跑腿单不再自己收钱，登记"这笔钱已经随来源单收进担保持有"（owner 2026-11-09 拍板）。
-- 为什么要有这一列而不是靠推断：来源单已付款 + 有付款账户既可能是"本单自己被付过"，
-- 也可能是"钱在来源单的合票里"。退款要不要单独退、对账算哪一笔，全靠这个事实区分，不能猜。
ALTER TABLE errand_order
    ADD COLUMN covered_by_source_order TINYINT(1) NOT NULL DEFAULT 0
        COMMENT '跑腿费是否随来源单（二手商品款）一次性代收：1=钱在平台担保持有、本单不再单独收款，退款走来源单；0=独立收款'
        AFTER holding_account_id;
