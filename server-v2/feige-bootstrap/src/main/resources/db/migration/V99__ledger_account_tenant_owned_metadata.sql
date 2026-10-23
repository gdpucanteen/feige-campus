-- V99: ledger_account 的元数据对齐"按学校记账"
--
-- 行为侧已经删掉 findPlatformAccount 的 tenant_id IS NULL 公共户回退（见 JooqLedgerRepository），
-- 但列注释与 schema_catalog 的说明还停在旧模型："平台担保池/收入户无学校归属，tenant_id 只做审计归属"。
-- 这里只改元数据，不改可空性、不动任何数据行：
--   * tenant_id 保持可空是历史形状（改 NOT NULL 需要重建表，而空行本来就不该存在）；
--   * 说明改成真相：平台科目也必须挂学校，NULL 不是可配置选项。
UPDATE schema_catalog
   SET tenant_nullable_reason = '平台科目按学校一行（V97 播种 / 建校开户）；tenant_id 列可空只是历史形状，读取侧不接受 NULL'
 WHERE table_name = 'ledger_account';

ALTER TABLE ledger_account
    MODIFY COLUMN tenant_id BIGINT NULL
        COMMENT '所属学校；平台科目也必须挂学校（V97/建校开户按校一行），NULL 仅为历史形状、读取侧不接受',
    ALGORITHM = INPLACE, LOCK = NONE;
