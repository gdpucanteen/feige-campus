CREATE TABLE secondhand_handoff (
    tenant_id       BIGINT       NOT NULL,
    order_id        BINARY(16)   NOT NULL,
    version         BIGINT       NOT NULL,
    order_version   BIGINT       NOT NULL,
    policy_revision BIGINT       NOT NULL,
    code_ciphertext VARBINARY(64) NULL,
    attempts        TINYINT      NOT NULL,
    issued_at       DATETIME(6)  NOT NULL,
    expires_at      DATETIME(6)  NOT NULL,
    revoked_at      DATETIME(6)  NULL,
    verified_at     DATETIME(6)  NULL,
    PRIMARY KEY (tenant_id, order_id),
    CONSTRAINT fk_secondhand_handoff_order FOREIGN KEY (tenant_id, order_id)
        REFERENCES secondhand_order (tenant_id, id),
    CONSTRAINT ck_secondhand_handoff_versions CHECK (version > 0 AND order_version >= 0 AND policy_revision > 0),
    CONSTRAINT ck_secondhand_handoff_attempts CHECK (attempts BETWEEN 0 AND 5),
    CONSTRAINT ck_secondhand_handoff_expiry CHECK (expires_at > issued_at),
    CONSTRAINT ck_secondhand_handoff_verification CHECK (
        (verified_at IS NULL AND code_ciphertext IS NOT NULL)
        OR (verified_at IS NOT NULL AND code_ciphertext IS NULL AND revoked_at IS NULL
            AND verified_at >= issued_at AND verified_at < expires_at)
    )
) ENGINE = InnoDB COMMENT = '二手面交码及一次性交接核验凭证';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES ('secondhand_handoff', 'TENANT_OWNED', 'tenant_id', NULL, 0, 'code_ciphertext',
        NULL, NULL, 'commerce', 'V259__secondhand_handoff.sql');
