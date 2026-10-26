-- V106：账本唯一键补性质维度。
--
-- V103 的 (tenant_id, kind, owner_key, currency) 会把"同校、同科目、同币种、性质不同"的两条
-- 平台行判成重复；而平台科目的定位坐标本来就含 nature（findPlatformAccount(tenant, type, nature)）：
-- 例如平台现金 USER_WALLET/ASSET 与额度池 USER_WALLET/LIABILITY 是两条不同的行。
-- 用户侧科目性质由 kind 决定，补上 nature 不改变其唯一性语义。
ALTER TABLE ledger_account
    DROP INDEX uk_ledger_account_tenant,
    ADD UNIQUE KEY uk_ledger_account_tenant_nature (tenant_id, kind, owner_key, currency, account_nature);
