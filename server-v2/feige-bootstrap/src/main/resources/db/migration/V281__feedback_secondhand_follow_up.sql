ALTER TABLE feedback_ticket ADD UNIQUE KEY uk_feedback_tenant_id (tenant_id, id);

CREATE TABLE feedback_ticket_secondhand_source (
    tenant_id BIGINT NOT NULL,
    ticket_id BINARY(16) NOT NULL,
    source_type VARCHAR(24) NOT NULL,
    source_id BINARY(16) NOT NULL,
    PRIMARY KEY (tenant_id, ticket_id),
    CONSTRAINT fk_feedback_sh_source_ticket FOREIGN KEY (tenant_id, ticket_id) REFERENCES feedback_ticket (tenant_id, id),
    CONSTRAINT ck_feedback_sh_source_type CHECK (source_type IN ('SECONDHAND_LISTING', 'SECONDHAND_ORDER'))
) ENGINE=InnoDB COMMENT='TENANT_OWNED source verified when the submitter opened the ticket';

CREATE TABLE feedback_ticket_supplement (
    tenant_id BIGINT NOT NULL,
    ticket_id BINARY(16) NOT NULL,
    id BINARY(16) NOT NULL,
    submitter_id BINARY(16) NOT NULL,
    request_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    body_ciphertext BLOB NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, ticket_id, id),
    UNIQUE KEY uk_feedback_supplement_request (tenant_id, ticket_id, request_key),
    CONSTRAINT fk_feedback_supplement_ticket FOREIGN KEY (tenant_id, ticket_id) REFERENCES feedback_ticket (tenant_id, id)
) ENGINE=InnoDB COMMENT='TENANT_OWNED encrypted text from the feedback ticket submitter';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('feedback_ticket_secondhand_source', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'platform', 'V281__feedback_secondhand_follow_up.sql'),
    ('feedback_ticket_supplement', 'TENANT_OWNED', 'tenant_id', 'submitter_id', 1, 'submitter_id,body_ciphertext',
     NULL, NULL, 'platform', 'V281__feedback_secondhand_follow_up.sql');
