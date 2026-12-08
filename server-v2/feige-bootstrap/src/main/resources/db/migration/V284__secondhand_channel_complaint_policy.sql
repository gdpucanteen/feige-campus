CREATE TABLE secondhand_channel_complaint_policy (
    id BINARY(16) NOT NULL,
    tenant_id BIGINT NOT NULL,
    channel VARCHAR(16) NULL,
    merchant_ref VARCHAR(96) NULL,
    scope_channel VARCHAR(16) NOT NULL DEFAULT '',
    scope_merchant VARCHAR(96) NOT NULL DEFAULT '',
    enabled TINYINT(1) NOT NULL,
    response_minutes INT NULL,
    escalation_assignee_id BINARY(16) NULL,
    version BIGINT NOT NULL,
    updated_by BINARY(16) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sh_complaint_policy_scope (tenant_id, scope_channel, scope_merchant),
    KEY idx_sh_complaint_policy_tenant (tenant_id, channel, merchant_ref),
    CONSTRAINT ck_sh_complaint_policy_channel CHECK (channel IS NULL OR channel IN ('WECHAT', 'TIANQUE')),
    CONSTRAINT ck_sh_complaint_policy_scope CHECK (
        (channel IS NULL AND merchant_ref IS NULL AND scope_channel = '' AND scope_merchant = '')
        OR (channel IS NOT NULL AND merchant_ref IS NULL AND scope_channel = channel AND scope_merchant = '')
        OR (channel IS NOT NULL AND merchant_ref IS NOT NULL AND scope_channel = channel AND scope_merchant = merchant_ref)
    ),
    CONSTRAINT ck_sh_complaint_policy_enabled CHECK (
        (enabled = 0 AND response_minutes IS NULL AND escalation_assignee_id IS NULL)
        OR (enabled = 1 AND response_minutes BETWEEN 1 AND 43200)
    ),
    CONSTRAINT ck_sh_complaint_policy_version CHECK (version > 0)
) ENGINE=InnoDB COMMENT='TENANT_OWNED 渠道投诉响应期限与人工升级默认值，无外部通知集成';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_channel_complaint_policy', 'TENANT_OWNED', 'tenant_id', 'updated_by', 0,
     'merchant_ref,escalation_assignee_id,updated_by', NULL, NULL, 'commerce',
     'V284__secondhand_channel_complaint_policy.sql');

ALTER TABLE secondhand_channel_complaint
    DROP CHECK ck_sh_complaint_assignment,
    ADD CONSTRAINT ck_sh_complaint_assignment CHECK (
        (assignee_id IS NULL AND response_due_at IS NULL)
        OR (response_due_at IS NOT NULL)
    );
