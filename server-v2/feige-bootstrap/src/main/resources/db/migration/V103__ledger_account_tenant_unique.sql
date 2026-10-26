-- V103: ledger_account 唯一键按“学校 + 科目 + 所有者 + 币种”收口。
--
-- 旧唯一键 (kind, owner_id, currency) 不含 tenant：多校区用户第二次开 USER_WALLET 会撞键，
-- 回读还可能命中另一所学校的账户；平台科目 owner_id 为 NULL 时 MySQL 唯一索引又不约束 NULL，
-- 同一学校可以并存多个平台现金户/担保户，capture 随机落到其中一行。
--
-- owner_key 把 NULL owner 归一成全零哨兵；UUIDv7 永远不会是全零，因此不会与真实账号碰撞。
-- 新键与 JooqLedgerRepository 的读取谓词同坐标：tenant_id + kind + owner + currency。
ALTER TABLE ledger_account
    ADD COLUMN owner_key BINARY(16)
        GENERATED ALWAYS AS (COALESCE(owner_id, 0x00000000000000000000000000000000)) STORED,
    DROP INDEX uk_ledger_account,
    ADD UNIQUE KEY uk_ledger_account_tenant (tenant_id, kind, owner_key, currency);
