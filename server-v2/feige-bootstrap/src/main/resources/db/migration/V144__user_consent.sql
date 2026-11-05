-- =====================================================================================
-- V144 用户同意记录（user_consent）——审计台账 V-20（PIPL 13/14 条 + 微信审核「同意可举证」）
--
-- 口径：
--   * 同意是账号级事实：uk_user_consent (account_id, doc_key, doc_version) 不含 tenant_id——
--     同一账号对同一协议版本只记一条首次同意（INSERT 撞键 = 幂等重放，应用层回 200 空结果），
--     切校/换租户不产生重复行；协议版本升级后再次同意落新行（doc_version 不同）。
--   * tenant_id 记录「同意发生在哪个校区」（注册时的 homeSchool / 再同意时的当前租户），
--     与库内其余 TENANT_OWNED 表同一登记口径；读路径按 account_id 取（同意记录跟随账号，
--     不随当前租户收窄——注销与合规举证都以账号为单位）。
--   * append-only：只 INSERT 不 UPDATE/DELETE，历史行保留即举证链。
--   * doc_key/doc_version 引用 agreement_document（V109，GLOBAL）：写入前由应用层校验
--     docKey 属于可同意键集且 version 等于该协议当前 PUBLISHED 版本；本表不建外键
--     （跨上下文只读引用，协议行更新不改写已落同意事实）。
-- =====================================================================================

CREATE TABLE user_consent (
    id           BINARY(16)  NOT NULL,
    tenant_id    BIGINT      NOT NULL COMMENT '同意发生时的校区（注册校区 / 再同意时的当前租户）',
    account_id   BINARY(16)  NOT NULL COMMENT '同意人账号',
    doc_key      VARCHAR(64) NOT NULL COMMENT '协议键（USER_AGREEMENT / PRIVACY_POLICY / RIDER_AGREEMENT）',
    doc_version  VARCHAR(32) NOT NULL COMMENT '同意的协议版本（= agreement_document 当时 PUBLISHED 版本）',
    consented_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_consent (account_id, doc_key, doc_version),
    KEY idx_consent_account (account_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：用户协议同意事实（append-only，合规可举证）';

-- schema_catalog 登记：TENANT_OWNED（tenant_id + account_id 归属），append-only 事实表。
-- 无 *_ciphertext 列，pii_columns 不登记；协议版本与同意时刻本身不是脱敏对象。
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('user_consent', 'TENANT_OWNED', 'tenant_id', 'account_id', 1, NULL,
     NULL, NULL, 'identity', 'V144__user_consent.sql');
