-- U172：回滚卖家包邮·平台垫付事实列。
-- 前提：没有进行中的垫付跑腿单——否则这些单在结算侧会失去扣回依据。
ALTER TABLE errand_order
    DROP COLUMN seller_payout_advance;
