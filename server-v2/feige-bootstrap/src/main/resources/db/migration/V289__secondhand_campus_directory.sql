CREATE TABLE secondhand_campus_directory (
    tenant_id BIGINT NOT NULL,
    version BIGINT NOT NULL,
    PRIMARY KEY (tenant_id),
    CONSTRAINT fk_sh_campus_directory_school FOREIGN KEY (tenant_id) REFERENCES school (id),
    CONSTRAINT ck_sh_campus_directory_version CHECK (version > 0)
) ENGINE=InnoDB;

CREATE TABLE secondhand_campus (
    tenant_id BIGINT NOT NULL,
    id BINARY(16) NOT NULL,
    name VARCHAR(36) NOT NULL,
    enabled BOOLEAN NOT NULL,
    PRIMARY KEY (tenant_id, id),
    CONSTRAINT fk_sh_campus_directory FOREIGN KEY (tenant_id) REFERENCES secondhand_campus_directory (tenant_id)
) ENGINE=InnoDB;

ALTER TABLE secondhand_listing
    ADD COLUMN campus_id BINARY(16) NULL,
    ADD COLUMN first_on_sale_campus_id BINARY(16) NULL,
    ADD CONSTRAINT ck_sh_listing_campus_snapshot CHECK (first_on_sale_campus_id IS NULL OR first_on_sale_at IS NOT NULL),
    ADD KEY idx_sh_listing_campus_latest (tenant_id, campus_id, state, id),
    ADD KEY idx_sh_listing_first_campus (tenant_id, first_on_sale_campus_id, first_on_sale_at),
    ADD CONSTRAINT fk_sh_listing_campus FOREIGN KEY (tenant_id, campus_id) REFERENCES secondhand_campus (tenant_id, id),
    ADD CONSTRAINT fk_sh_listing_first_campus FOREIGN KEY (tenant_id, first_on_sale_campus_id)
        REFERENCES secondhand_campus (tenant_id, id);

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_campus_directory', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'commerce',
     'V289__secondhand_campus_directory.sql'),
    ('secondhand_campus', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'commerce',
     'V289__secondhand_campus_directory.sql');
