-- Searchable, non-PII projection of media references inside encrypted arbitration documents.
CREATE TABLE secondhand_arbitration_evidence_media (
    tenant_id   BIGINT      NOT NULL,
    order_id    BINARY(16)  NOT NULL,
    evidence_id BINARY(16)  NOT NULL,
    media_id    BINARY(16)  NOT NULL,
    created_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (order_id, evidence_id),
    KEY idx_sh_arbitration_evidence_media (media_id),
    KEY idx_sh_arbitration_evidence_tenant (tenant_id, order_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
  COMMENT = 'TENANT_OWNED: media references from encrypted secondhand arbitration evidence';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_arbitration_evidence_media', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V231__secondhand_arbitration_evidence_media.sql');
