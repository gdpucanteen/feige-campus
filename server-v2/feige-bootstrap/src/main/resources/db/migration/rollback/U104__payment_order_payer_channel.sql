-- U104：回滚支付订单的渠道侧付款人标识。
-- 先删二级索引再删列：索引依赖该列，逆序执行才能在各版本 MySQL 上稳定回滚。
DROP INDEX idx_payment_order_payer_channel ON payment_order;

ALTER TABLE payment_order
    DROP COLUMN payer_channel_id;
