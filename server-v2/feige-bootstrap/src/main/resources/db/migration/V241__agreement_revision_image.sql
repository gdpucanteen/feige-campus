CREATE TABLE agreement_revision_image (
    revision_id BINARY(16)  NOT NULL,
    media_id    BINARY(16)  NOT NULL,
    sha256      CHAR(64)    NOT NULL,
    PRIMARY KEY (revision_id, media_id),
    KEY idx_agreement_revision_image_media (media_id),
    CONSTRAINT fk_agreement_revision_image_revision FOREIGN KEY (revision_id) REFERENCES agreement_revision (id),
    CONSTRAINT fk_agreement_revision_image_media FOREIGN KEY (media_id) REFERENCES media_object (id)
) ENGINE = InnoDB COMMENT = '已发布平台规则修订引用的图片及发布时摘要';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('agreement_revision_image', 'GLOBAL', NULL, NULL, 1, NULL, NULL,
     '平台协议版本发布后由所有学校共同读取', 'platform', 'V241__agreement_revision_image.sql');
