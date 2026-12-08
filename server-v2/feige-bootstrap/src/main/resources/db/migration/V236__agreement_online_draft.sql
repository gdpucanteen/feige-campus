CREATE TABLE agreement_online_draft (
    doc_key       VARCHAR(64)  NOT NULL,
    title         VARCHAR(128) NOT NULL,
    content       LONGTEXT     NOT NULL,
    version       VARCHAR(32)  NOT NULL,
    edit_revision BIGINT       NOT NULL,
    updated_by    VARCHAR(64)  NULL,
    updated_at    DATETIME(6)  NOT NULL,
    created_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (doc_key),
    CONSTRAINT fk_agreement_online_draft_document FOREIGN KEY (doc_key)
        REFERENCES agreement_document (doc_key),
    CONSTRAINT ck_agreement_online_draft_revision CHECK (edit_revision >= 0)
) ENGINE = InnoDB COMMENT = '已发布协议下一版草稿；公开正文继续读取 agreement_document';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('agreement_online_draft', 'GLOBAL', NULL, NULL, 0, NULL,
     NULL, '平台协议和规则由所有学校共享', 'platform', 'V236__agreement_online_draft.sql');
