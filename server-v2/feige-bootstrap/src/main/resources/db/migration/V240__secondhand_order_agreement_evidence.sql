ALTER TABLE secondhand_order
    ADD UNIQUE KEY uk_secondhand_order_terms_owner (tenant_id, id, buyer_id);

CREATE TABLE secondhand_order_agreement (
    tenant_id                 BIGINT       NOT NULL,
    order_id                  BINARY(16)   NOT NULL,
    buyer_id                  BINARY(16)   NOT NULL,
    doc_key                   VARCHAR(64)  NOT NULL,
    revision_id               BINARY(16)   NOT NULL,
    doc_version               VARCHAR(32)  NOT NULL,
    title                     VARCHAR(128) NOT NULL,
    content_sha256            BINARY(32)   NOT NULL,
    published_at              DATETIME(6)  NOT NULL,
    bound_at                  DATETIME(6)  NOT NULL,
    explicit_consent_required TINYINT(1)   NOT NULL,
    consented_at              DATETIME(6)  NULL,
    PRIMARY KEY (tenant_id, order_id, doc_key),
    KEY idx_secondhand_order_agreement_revision (doc_key, revision_id),
    KEY idx_secondhand_order_agreement_owner (tenant_id, order_id, buyer_id),
    CONSTRAINT fk_secondhand_order_agreement_order FOREIGN KEY (tenant_id, order_id, buyer_id)
        REFERENCES secondhand_order (tenant_id, id, buyer_id),
    CONSTRAINT fk_secondhand_order_agreement_revision FOREIGN KEY (revision_id)
        REFERENCES agreement_revision (id),
    CONSTRAINT ck_secondhand_order_agreement_consent CHECK (
        explicit_consent_required IN (0, 1)
        AND (explicit_consent_required = 0 OR consented_at IS NOT NULL)
    )
) ENGINE = InnoDB COMMENT = '二手订单适用条款修订快照引用及买家明确同意证据';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_order_agreement', 'TENANT_OWNED', 'tenant_id', 'buyer_id', 1, NULL, NULL,
     NULL, 'commerce',
     'V240__secondhand_order_agreement_evidence.sql');
