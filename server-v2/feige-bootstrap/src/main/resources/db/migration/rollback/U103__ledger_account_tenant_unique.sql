-- U103: 回到旧唯一键。仅在确认库内不存在“同 (kind, owner, currency) 多租户行”时执行；
-- 否则旧唯一键会建失败（这正是 V103 要修的跨校撞户）。
ALTER TABLE ledger_account
    DROP INDEX uk_ledger_account_tenant,
    DROP COLUMN owner_key,
    ADD UNIQUE KEY uk_ledger_account (kind, owner_id, currency);
