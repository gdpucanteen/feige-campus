-- 校级跑腿营业闸与区域时区。缺失策略时由应用按旧行为解释为启用 + UTC；不回填或改写区域分钟。
CREATE TABLE errand_school_policy (
    tenant_id       BIGINT       NOT NULL,
    publish_enabled TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '是否允许本校创建新跑腿单',
    accept_enabled  TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '是否允许本校骑手接新单',
    time_zone_id    VARCHAR(64)  NOT NULL DEFAULT 'UTC' COMMENT '区域开闭时段解释使用的 IANA ZoneId',
    row_version     BIGINT       NOT NULL DEFAULT 1,
    updated_by      BINARY(16)   NOT NULL,
    updated_at      DATETIME(6)  NOT NULL,
    change_reason   VARCHAR(500) NOT NULL,
    PRIMARY KEY (tenant_id)
) ENGINE=InnoDB COMMENT='TENANT_OWNED：学校跑腿新业务开关与区域营业时区';

CREATE TABLE errand_school_policy_audit (
    id                    BINARY(16)   NOT NULL,
    tenant_id             BIGINT       NOT NULL,
    version               BIGINT       NOT NULL,
    before_publish_enabled TINYINT(1)  NOT NULL,
    after_publish_enabled  TINYINT(1)  NOT NULL,
    before_accept_enabled  TINYINT(1)  NOT NULL,
    after_accept_enabled   TINYINT(1)  NOT NULL,
    before_time_zone_id    VARCHAR(64) NOT NULL,
    after_time_zone_id     VARCHAR(64) NOT NULL,
    change_reason          VARCHAR(500) NOT NULL,
    operator_id            BINARY(16)  NOT NULL,
    created_at             DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_errand_school_policy_audit_version (tenant_id, version),
    KEY idx_errand_school_policy_audit_history (tenant_id, created_at, id)
) ENGINE=InnoDB COMMENT='TENANT_OWNED append-only：学校跑腿策略前后值与变更理由';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('errand_school_policy', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V197__errand_school_policy_timezone.sql'),
    ('errand_school_policy_audit', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V197__errand_school_policy_timezone.sql');
