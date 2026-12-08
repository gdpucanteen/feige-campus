CREATE TABLE agreement_publication_schedule (
    id                  BINARY(16)   NOT NULL,
    doc_key             VARCHAR(64)  NOT NULL,
    draft_edit_revision BIGINT       NOT NULL,
    effective_at        DATETIME(6)  NOT NULL,
    status              VARCHAR(16)  NOT NULL,
    scheduled_by        VARCHAR(64)  NOT NULL,
    reason              VARCHAR(200) NOT NULL,
    created_at          DATETIME(6)  NOT NULL,
    processed_at        DATETIME(6)  NULL,
    failure_reason      VARCHAR(64)  NULL,
    resolved_by         VARCHAR(64)  NULL,
    active_doc_key      VARCHAR(64) GENERATED ALWAYS AS
        (CASE WHEN status = 'SCHEDULED' THEN doc_key ELSE NULL END) STORED,
    PRIMARY KEY (id),
    UNIQUE KEY uk_agreement_schedule_active (active_doc_key),
    KEY idx_agreement_schedule_due (status, effective_at, id),
    KEY idx_agreement_schedule_history (doc_key, created_at, id),
    CONSTRAINT fk_agreement_schedule_document FOREIGN KEY (doc_key)
        REFERENCES agreement_document (doc_key),
    CONSTRAINT ck_agreement_schedule_revision CHECK (draft_edit_revision >= 0),
    CONSTRAINT ck_agreement_schedule_status CHECK (status IN ('SCHEDULED', 'APPLIED', 'CANCELLED', 'FAILED'))
) ENGINE = InnoDB COMMENT = '协议规则预约发布及执行结果；已结束排期保留以供追溯';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('agreement_publication_schedule', 'GLOBAL', NULL, NULL, 0, NULL,
     NULL, '平台协议和规则由所有学校共享', 'platform', 'V238__agreement_publication_schedule.sql');
