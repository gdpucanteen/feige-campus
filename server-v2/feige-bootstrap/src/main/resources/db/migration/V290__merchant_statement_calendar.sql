CREATE TABLE merchant_statement_policy (
    tenant_id BIGINT NOT NULL,
    channel VARCHAR(32) NOT NULL,
    merchant_id VARCHAR(96) NOT NULL,
    version BIGINT NOT NULL,
    enabled BOOLEAN NOT NULL,
    billing_zone VARCHAR(64) NOT NULL,
    release_minute SMALLINT NOT NULL,
    lookback_days SMALLINT NOT NULL,
    retry_minutes SMALLINT NOT NULL,
    missing_after_minutes SMALLINT NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, channel, merchant_id),
    CONSTRAINT ck_merchant_statement_policy CHECK (version > 0 AND release_minute BETWEEN 0 AND 1439
        AND lookback_days BETWEEN 1 AND 31 AND retry_minutes BETWEEN 0 AND 1440
        AND missing_after_minutes BETWEEN 1 AND 1440)
) ENGINE=InnoDB;

CREATE TABLE merchant_statement_snapshot (
    tenant_id BIGINT NOT NULL,
    channel VARCHAR(32) NOT NULL,
    merchant_id VARCHAR(96) NOT NULL,
    statement_date DATE NOT NULL,
    digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    line_count INT NOT NULL,
    accepted BOOLEAN NOT NULL,
    observed_at DATETIME(6) NOT NULL,
    accepted_once TINYINT GENERATED ALWAYS AS (CASE WHEN accepted THEN 1 ELSE NULL END) STORED,
    PRIMARY KEY (tenant_id, channel, merchant_id, statement_date, digest),
    UNIQUE KEY uk_merchant_statement_accepted (tenant_id, channel, merchant_id, statement_date, accepted_once),
    CONSTRAINT ck_merchant_statement_snapshot_lines CHECK (line_count >= 0)
) ENGINE=InnoDB;

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('merchant_statement_policy', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'money',
     'V290__merchant_statement_calendar.sql'),
    ('merchant_statement_snapshot', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL, NULL, NULL, 'money',
     'V290__merchant_statement_calendar.sql');
