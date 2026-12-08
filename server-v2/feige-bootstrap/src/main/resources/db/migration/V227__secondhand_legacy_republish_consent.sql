CREATE TABLE secondhand_legacy_republish_consent (
    tenant_id              BIGINT       NOT NULL,
    source_listing_id      BINARY(16)   NOT NULL,
    republished_listing_id BINARY(16)   NOT NULL,
    seller_id              BINARY(16)   NOT NULL,
    source_version         BIGINT       NOT NULL,
    consent_version        VARCHAR(64)  NOT NULL,
    consented_at           DATETIME(6)  NOT NULL,
    PRIMARY KEY (tenant_id, source_listing_id),
    UNIQUE KEY uk_legacy_republish_target (tenant_id, republished_listing_id),
    KEY idx_legacy_republish_seller (tenant_id, seller_id, consented_at)
) ENGINE=InnoDB COMMENT='TENANT_OWNED append-only: explicit author consent and immutable mapping from historical anonymous listing to a new identified listing';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_legacy_republish_consent', 'TENANT_OWNED', 'tenant_id', 'seller_id', 1, NULL,
     2555, NULL, 'commerce', 'V227__secondhand_legacy_republish_consent.sql');
