-- U105：回滚唯一键的性质维度，恢复 V103 的 (tenant, kind, owner_key, currency)。
ALTER TABLE ledger_account
    DROP INDEX uk_ledger_account_tenant_nature,
    ADD UNIQUE KEY uk_ledger_account_tenant (tenant_id, kind, owner_key, currency);
