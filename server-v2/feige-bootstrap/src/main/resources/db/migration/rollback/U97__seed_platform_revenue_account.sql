-- U97: 回滚 V97（平台收入户播种）
--
-- id 与 V97 同一套确定性派生（合法 UUIDv7 形状，低 15 位十六进制 = 学校 id），
-- 因此这里只可能命中 V97 播下的行。
-- 只删"从未发生资金变动"的行：余额或冻结额非零说明已经有分录落到这个户上，
-- 删掉它会让 money_ledger_entry 指向一个不存在的科目，比留下一个空收入户严重得多。
DELETE FROM ledger_account
 WHERE kind = 'PLATFORM_REVENUE'
   AND currency = 'CNY'
   AND owner_id IS NULL
   AND balance_minor = 0
   AND frozen_minor = 0
   AND id = UNHEX(CONCAT('000000000000', '7', '000', '8', LPAD(HEX(tenant_id), 15, '0')));
