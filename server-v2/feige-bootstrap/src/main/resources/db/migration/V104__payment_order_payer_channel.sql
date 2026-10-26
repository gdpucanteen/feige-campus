-- V104：支付订单补渠道侧付款人标识。
--
-- 背景：微信 V3 JSAPI 下单要求 payer.openid，天阙 PaaS 统一下单要求 userId（微信渠道
-- 传 openid）。此前 PaymentOrder 只记内部 userId，渠道网关外呼时拿不到付款人在渠道侧的
-- 标识，JSAPI 下单要么缺参必败、要么根本无法组装请求。入口（充值/二手/跑腿收款）在
-- 创建支付意图时从微信绑定解析 openid 落进本列，worker 外呼与对账都以订单行为准。
--
-- 可空：不走渠道网关的订单没有渠道付款人；渠道网关下单时必查（缺值 503，
-- 宁可拒绝也不向渠道发无 payer 的必败请求）。
ALTER TABLE payment_order
    ADD COLUMN payer_channel_id VARCHAR(128) NULL;

CREATE INDEX idx_payment_order_payer_channel ON payment_order (tenant_id, payer_channel_id);
