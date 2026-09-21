-- 切换排练夹具：一组自洽的小型资金事实（余额 = 分录净额，方便恢复后逐数对账）
-- 钱包：X'...aaa1'（tenant 7），可用余额 3000 = TOP_UP 5000 - PURCHASE 2000
INSERT INTO wallet_account (account_id, tenant_id, wallet_ledger_id, available_minor, frozen_minor, version, updated_at)
VALUES (X'aaaa000000000000000000000000aaa1', 7, X'bbbb000000000000000000000000bbb1', 3000, 0, 2, UTC_TIMESTAMP(6));

INSERT INTO money_ledger_entry (id, business_event_id, account_id, direction, amount_minor, currency, balance_after, source_type, source_id, occurred_at)
VALUES (X'eeee0000000000000000000000000001', 'evt-cutover-topup-1', X'bbbb000000000000000000000000bbb1', 'CREDIT', 5000, 'CNY', 5000, 'TOP_UP', X'aaaa000000000000000000000000aaa1', UTC_TIMESTAMP(6));

INSERT INTO money_ledger_entry (id, business_event_id, account_id, direction, amount_minor, currency, balance_after, source_type, source_id, occurred_at)
VALUES (X'eeee0000000000000000000000000002', 'evt-cutover-purchase-1', X'bbbb000000000000000000000000bbb1', 'DEBIT', 2000, 'CNY', 3000, 'SECONDHAND_PURCHASE', X'aaaa000000000000000000000000aaa1', UTC_TIMESTAMP(6));

INSERT INTO payment_order (id, tenant_id, payer_id, business_type, business_id, amount_minor, currency, state, channel, out_trade_no, idempotency_key, paid_at, created_at, updated_at)
VALUES (X'ffff0000000000000000000000000001', 7, X'aaaa000000000000000000000000aaa1', 'TOP_UP', X'aaaa000000000000000000000000aaa1', 5000, 'CNY', 'PAID', 'VIRTUAL', 'V2CUTOVERREHEARSAL0001', 'idem-cutover-rehearsal-1', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));
