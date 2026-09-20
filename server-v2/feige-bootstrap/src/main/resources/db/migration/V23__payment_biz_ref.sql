-- =====================================================================================
-- V23 支付业务归属落点：
--
-- AdminOrderRecord/PaymentOrder 契约必填 bizType/bizId（这笔支付为哪笔业务而发起），
-- 而支付表此前只有入账账户与渠道锚——业务归属在 V1 由"谁发起支付"的调用方携带，
-- V2 的 CreatePaymentCommand 此前没有承载位。
-- 可空列：钱包充值由交付层填 WALLET_TOP_UP + 钱包账户；交易类支付随上下文接入补齐。
-- 历史行回读 NULL（映射层按"无事实省略"处理，不做非空校验——V15 教训）。
-- =====================================================================================

ALTER TABLE payment_order
    ADD COLUMN biz_type VARCHAR(32) NULL COMMENT '业务类型（契约 PaymentBizType 枚举名）',
    ADD COLUMN biz_id   BINARY(16)  NULL COMMENT '业务对象 ID（枚举对应的业务实体）';
