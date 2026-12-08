CREATE TABLE agreement_revision (
    id            BINARY(16)  NOT NULL COMMENT 'UUIDv7 发布修订标识',
    doc_key       VARCHAR(64) NOT NULL,
    doc_version   VARCHAR(32) NOT NULL,
    title         VARCHAR(128) NOT NULL,
    content       LONGTEXT    NOT NULL,
    published_by  VARCHAR(64) NULL,
    published_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_agreement_revision_version (doc_key, doc_version),
    KEY idx_agreement_revision_doc (doc_key, id)
) ENGINE = InnoDB COMMENT = '平台协议/规则发布时原文快照；只追加，不改写旧版本';

INSERT INTO agreement_revision
    (id, doc_key, doc_version, title, content, published_by, published_at)
SELECT UNHEX(CONCAT(
           LPAD(HEX(TIMESTAMPDIFF(MICROSECOND, '1970-01-01 00:00:00', updated_at) DIV 1000), 12, '0'),
           '7', SUBSTRING(SHA2(CONCAT(doc_key, ':', version), 256), 1, 3),
           '8', SUBSTRING(SHA2(CONCAT(doc_key, ':', version), 256), 4, 15))),
       doc_key, version, title, content, updated_by, updated_at
FROM agreement_document
WHERE status = 'PUBLISHED';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('agreement_revision', 'GLOBAL', NULL, NULL, 1, NULL,
     NULL, '平台协议和规则由所有学校共享', 'platform', 'V234__agreement_published_revision.sql');
