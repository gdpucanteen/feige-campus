-- U96: 回滚 V96（担保支付单 live 唯一）
-- 先删唯一索引再删生成列；两步都只作用于 V96 新增对象，不影响 payment_order 既有列。
DROP INDEX uk_payment_escrow_live ON payment_order;

ALTER TABLE payment_order DROP COLUMN live_escrow_biz_key;
