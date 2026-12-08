-- 仅清理未承载账务事实的空补贴科目。已发生补贴拨付时保留账户，避免账本分录失去账户引用。
DELETE FROM ledger_account
 WHERE kind = 'PLATFORM_SUBSIDY'
   AND currency = 'CNY'
   AND account_nature = 'LIABILITY'
   AND owner_id IS NULL
   AND balance_minor = 0
   AND frozen_minor = 0
   AND id = UNHEX(CONCAT('000000000000', '7', '000', '8001', LPAD(HEX(tenant_id), 12, '0')))
   AND NOT EXISTS (SELECT 1 FROM money_ledger_entry e WHERE e.account_id = ledger_account.id);
