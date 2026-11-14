-- U181：回滚"拆除平台风险准备金"。
-- 恢复顺序与 V181 相反：先补列，再建表，最后补 schema 目录登记。

ALTER TABLE `secondhand_seller_debt`
    ADD COLUMN `reserve_case_id` BINARY(16) NULL COMMENT '平台风险准备金代为赔付的补偿工单；NULL = 仍由卖家承担'
    AFTER `currency`;

CREATE TABLE `secondhand_risk_reserve_settings` (
    tenant_id            BIGINT      NOT NULL COMMENT '租户',
    enabled              TINYINT(1)  NOT NULL DEFAULT 0 COMMENT '风险准备金兜底开关（默认关闭，owner 口径）',
    per_case_limit_minor BIGINT      NOT NULL DEFAULT 20000 COMMENT '单笔兜底上限（分），硬上限 20000 = ¥200',
    revision             INT         NOT NULL DEFAULT 1 COMMENT '保存次数，每次更新 +1',
    updated_at           DATETIME(6) NOT NULL COMMENT '最后更新时间（UTC）',
    updated_by           BINARY(16)  NOT NULL COMMENT '最后操作人账号',
    PRIMARY KEY (tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '二手售后平台风险准备金兜底（单笔限额由运营自配，默认可关）';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_risk_reserve_settings', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'U181__drop_secondhand_risk_reserve.sql');