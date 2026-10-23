-- U99: 回滚 V99（只把元数据改回原样，不动数据、不改可空性）
UPDATE schema_catalog
   SET tenant_nullable_reason = '平台担保池/收入户无学校归属，tenant_id 只做审计归属'
 WHERE table_name = 'ledger_account';

ALTER TABLE ledger_account
    MODIFY COLUMN tenant_id BIGINT NULL
        COMMENT '平台级账户（担保池/收入户）为空，登记为 GLOBAL',
    ALGORITHM = INPLACE, LOCK = NONE;
