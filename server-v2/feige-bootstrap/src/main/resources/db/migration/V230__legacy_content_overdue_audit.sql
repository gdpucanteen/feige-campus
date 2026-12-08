-- Immutable metadata for automated overdue handling of legacy anonymous content.
-- Deliberately excludes content bodies, author IDs, titles, and contact details.
CREATE TABLE legacy_content_overdue_audit (
    id                 BINARY(16)   NOT NULL,
    tenant_id          BIGINT       NOT NULL,
    content_family     VARCHAR(24)  NOT NULL COMMENT 'SECONDHAND_LISTING/SECONDHAND_COMMENT/FORUM_COMMENT',
    content_id         BINARY(16)  NOT NULL,
    action             VARCHAR(24)  NOT NULL COMMENT 'SOFT_DELETE',
    source_state       VARCHAR(24)  NOT NULL,
    first_notice_at    DATETIME(6)  NOT NULL,
    response_deadline  DATETIME(6)  NOT NULL,
    acted_at           DATETIME(6)  NOT NULL,
    operator_id        BINARY(16)  NOT NULL COMMENT '系统处置操作主体',
    policy_revision    INT          NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_legacy_overdue_action (tenant_id, content_family, content_id, action),
    KEY idx_legacy_overdue_tenant_time (tenant_id, acted_at),
    CONSTRAINT chk_legacy_overdue_family CHECK (
        content_family IN ('SECONDHAND_LISTING', 'SECONDHAND_COMMENT', 'FORUM_COMMENT')
    ),
    CONSTRAINT chk_legacy_overdue_action CHECK (action = 'SOFT_DELETE'),
    CONSTRAINT chk_legacy_overdue_deadline CHECK (response_deadline >= first_notice_at),
    CONSTRAINT chk_legacy_overdue_revision CHECK (policy_revision >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
  COMMENT = 'TENANT_OWNED append-only：历史匿名内容到期处置元数据，不含正文或作者身份';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('legacy_content_overdue_audit', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V230__legacy_content_overdue_audit.sql');
