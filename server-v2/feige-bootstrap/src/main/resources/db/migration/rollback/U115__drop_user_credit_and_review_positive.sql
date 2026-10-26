-- U115: 回滚 V115（恢复 user_credit，摘掉两张评价表的 is_positive 列）
--
-- 回滚意味着信用分体系整体恢复：重建 user_credit（与 V112 同形，初始 100）并重新登记
-- schema_catalog；两张评价表的好评/差评标记列连同已落数据一并丢弃（append-only 评价事实
-- 本身不动，只删派生布尔列）。代码侧必须与表同时回退，不存在"只回退一半"的合法状态。

-- ---------------------------------------------------------------- 评价表：摘掉 is_positive
ALTER TABLE secondhand_transaction_rating DROP COLUMN is_positive;

ALTER TABLE errand_rating DROP COLUMN is_positive;

-- ---------------------------------------------------------------- 恢复 user_credit
CREATE TABLE user_credit (
    account_id    BINARY(16)  NOT NULL,
    credit_score  INT         NOT NULL DEFAULT 100 COMMENT '信用分：初始100；优秀>=95/良好>=80/一般>=60/待提升<60',
    updated_at    DATETIME(6) NOT NULL,
    PRIMARY KEY (account_id)
) ENGINE = InnoDB COMMENT 'USER_OWNED：用户信用分当前值；变动原因由服务层审计';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('user_credit', 'USER_OWNED', NULL, 'account_id', 0, NULL,
     NULL, '信用分是账号级事实，跨校跟随账号', 'identity', 'V112__user_growth.sql');
