INSERT INTO agreement_action_policy (action_key, edit_revision, updated_by, updated_at)
VALUES ('SECONDHAND_LISTING_PUBLISH', 0, 'system:migration', UTC_TIMESTAMP(6));

ALTER TABLE secondhand_listing ADD UNIQUE KEY uk_sh_listing_agreement_owner (tenant_id, id, seller_id);

CREATE TABLE secondhand_listing_publication (
    tenant_id BIGINT NOT NULL,
    listing_id BINARY(16) NOT NULL,
    listing_version BIGINT NOT NULL,
    seller_id BINARY(16) NOT NULL,
    actor_role VARCHAR(32) NOT NULL,
    action_key VARCHAR(24) NOT NULL,
    policy_revision BIGINT NOT NULL,
    published_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, listing_id, listing_version),
    KEY idx_sh_listing_publication_owner (tenant_id, listing_id, seller_id),
    CONSTRAINT fk_sh_listing_publication_owner FOREIGN KEY (tenant_id, listing_id, seller_id)
        REFERENCES secondhand_listing (tenant_id, id, seller_id),
    CONSTRAINT ck_sh_listing_publication_action CHECK (action_key IN ('PUBLISH', 'RELIST', 'LEGACY_REPUBLISH'))
) ENGINE=InnoDB COMMENT='卖家发布和再次上架的不可变条款证据批次，无历史数据回填';

CREATE TABLE secondhand_listing_publication_agreement (
    tenant_id BIGINT NOT NULL,
    listing_id BINARY(16) NOT NULL,
    listing_version BIGINT NOT NULL,
    revision_id BINARY(16) NOT NULL,
    content_sha256 BINARY(32) NOT NULL,
    consent_required TINYINT(1) NOT NULL,
    consented_at DATETIME(6) NULL,
    PRIMARY KEY (tenant_id, listing_id, listing_version, revision_id),
    CONSTRAINT fk_sh_listing_publication_agreement FOREIGN KEY (tenant_id, listing_id, listing_version)
        REFERENCES secondhand_listing_publication (tenant_id, listing_id, listing_version),
    CONSTRAINT fk_sh_listing_publication_revision FOREIGN KEY (revision_id) REFERENCES agreement_revision (id),
    CONSTRAINT ck_sh_listing_publication_consent CHECK (
        consent_required IN (0, 1) AND (consent_required = 0 OR consented_at IS NOT NULL)
    )
) ENGINE=InnoDB COMMENT='卖家逐版本明确同意与展示条款的发布事实';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_listing_publication', 'TENANT_OWNED', 'tenant_id', 'seller_id', 1, NULL,
     NULL, NULL, 'commerce', 'V283__secondhand_listing_agreement_evidence.sql'),
    ('secondhand_listing_publication_agreement', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V283__secondhand_listing_agreement_evidence.sql');
