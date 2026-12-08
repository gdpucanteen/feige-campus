CREATE TABLE im_attachment_retirement (
    message_id BINARY(16) NOT NULL,
    tenant_id BIGINT NOT NULL,
    media_id BINARY(16) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    completed_at DATETIME(6) NULL,
    lease_token BINARY(16) NULL,
    lease_until DATETIME(6) NULL,
    attempts INT NOT NULL DEFAULT 0,
    PRIMARY KEY (message_id),
    KEY idx_im_attachment_pending (completed_at, lease_until, created_at),
    KEY idx_im_attachment_media (tenant_id, media_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED: durable IM attachment retirement intent';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('im_attachment_retirement', 'TENANT_OWNED', 'tenant_id', NULL, 0, 'media_id',
     NULL, NULL, 'social', 'V212__im_attachment_retirement.sql');
