-- V273: 每校平台补贴负债池，与平台收入户分列，只有账本拨付后才可用于活动补贴。
-- UUIDv7 与建校开户适配器相同：00000000-0000-7000-8001-{tenant id 低 48 位}。
-- 已有余额不得作为新补贴预算来源，所有账户从零开始，仅从 PLATFORM_REVENUE 复式拨付。
INSERT INTO ledger_account (id, tenant_id, kind, owner_id, currency, account_nature,
                            balance_minor, frozen_minor, version, frozen, opened_at)
SELECT UNHEX(CONCAT('000000000000', '7', '000', '8001', LPAD(HEX(s.id), 12, '0'))),
       s.id, 'PLATFORM_SUBSIDY', NULL, 'CNY', 'LIABILITY', 0, 0, 1, 0, UTC_TIMESTAMP(6)
  FROM school s
 WHERE s.deleted_at IS NULL
   AND s.id > 0
   AND NOT EXISTS (SELECT 1 FROM ledger_account a
                    WHERE a.tenant_id = s.id
                      AND a.kind = 'PLATFORM_SUBSIDY'
                      AND a.currency = 'CNY'
                      AND a.account_nature = 'LIABILITY');
