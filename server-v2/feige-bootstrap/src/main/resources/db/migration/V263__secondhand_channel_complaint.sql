CREATE TABLE secondhand_channel_complaint (
    id                  BINARY(16)   NOT NULL,
    tenant_id           BIGINT       NOT NULL,
    channel             VARCHAR(16)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    merchant_ref        VARCHAR(96)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    complaint_ref       VARCHAR(96)  CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    local_status        VARCHAR(16)  NOT NULL,
    order_id            BINARY(16)   NULL,
    order_no            VARCHAR(64)  NULL,
    channel_status      VARCHAR(24)  NULL,
    channel_source_ref  VARCHAR(96)  CHARACTER SET ascii COLLATE ascii_bin NULL,
    channel_verified_at DATETIME(6)  NULL,
    channel_verified_by BINARY(16)   NULL,
    created_by          BINARY(16)   NOT NULL,
    created_at          DATETIME(6)  NOT NULL,
    updated_by          BINARY(16)   NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    version             BIGINT       NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sh_complaint_external (channel, merchant_ref, complaint_ref),
    KEY idx_sh_complaint_page (tenant_id, id),
    KEY idx_sh_complaint_status (tenant_id, local_status, id),
    KEY idx_sh_complaint_channel (tenant_id, channel, id),
    KEY idx_sh_complaint_status_channel (tenant_id, local_status, channel, id),
    KEY idx_sh_complaint_order (tenant_id, order_id),
    CONSTRAINT fk_sh_complaint_order FOREIGN KEY (tenant_id, order_id) REFERENCES secondhand_order (tenant_id, id),
    CONSTRAINT ck_sh_complaint_order_pair CHECK ((order_id IS NULL) = (order_no IS NULL)),
    CONSTRAINT ck_sh_complaint_channel_fact CHECK (
        (channel_status IS NULL AND channel_source_ref IS NULL AND channel_verified_at IS NULL AND channel_verified_by IS NULL)
        OR (channel_status IS NOT NULL AND channel_source_ref IS NOT NULL AND channel_verified_at IS NOT NULL AND channel_verified_by IS NOT NULL)
    ),
    CONSTRAINT ck_sh_complaint_version CHECK (version > 0)
) ENGINE = InnoDB COMMENT = '学校渠道投诉人工登记与独立渠道核实状态';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_channel_complaint', 'TENANT_OWNED', 'tenant_id', NULL, 0,
     'merchant_ref,complaint_ref,order_no,channel_source_ref,channel_verified_by,created_by,updated_by',
     NULL, NULL, 'commerce', 'V263__secondhand_channel_complaint.sql');
