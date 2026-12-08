-- Historical decisions remain valid; an old object reference cannot establish readiness.
ALTER TABLE student_verification
    ADD COLUMN evidence_progress VARCHAR(24) NOT NULL DEFAULT 'LEGACY_UNCONFIRMED',
    ADD COLUMN latest_evidence_version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN current_evidence_version BIGINT NULL,
    ADD COLUMN reviewed_evidence_version BIGINT NULL,
    ADD COLUMN occupied_student_number CHAR(64) GENERATED ALWAYS AS
        (CASE WHEN status IN ('PENDING','VERIFIED') THEN student_number_hmac ELSE NULL END) STORED,
    DROP INDEX uk_verification_number,
    ADD UNIQUE KEY uk_verification_number (tenant_id, occupied_student_number),
    ADD UNIQUE KEY uk_verification_school_id (tenant_id, id);

UPDATE student_verification SET evidence_progress = 'NOT_REQUIRED'
WHERE verification_type IN ('OFFLINE_COUNTER', 'EDU_EMAIL');

CREATE TABLE student_verification_evidence (
    evidence_id BINARY(16) NOT NULL,
    tenant_id BIGINT NOT NULL,
    verification_id BINARY(16) NOT NULL,
    evidence_version BIGINT NOT NULL,
    staging_object_key VARCHAR(256) NOT NULL,
    sealed_object_key VARCHAR(256) NULL,
    status VARCHAR(16) NOT NULL,
    upload_expires_at DATETIME(6) NOT NULL,
    confirmed_at DATETIME(6) NULL,
    byte_size BIGINT NULL,
    detected_mime VARCHAR(32) NULL,
    sha256 CHAR(64) NULL,
    purge_after DATETIME(6) NULL,
    PRIMARY KEY (evidence_id),
    UNIQUE KEY uk_verification_evidence_version (tenant_id, verification_id, evidence_version),
    UNIQUE KEY uk_verification_evidence_staging (staging_object_key),
    UNIQUE KEY uk_verification_evidence_sealed (sealed_object_key),
    KEY idx_verification_evidence_due (purge_after, evidence_id),
    CONSTRAINT fk_verification_evidence_owner FOREIGN KEY (tenant_id, verification_id)
        REFERENCES student_verification (tenant_id, id)
) ENGINE=InnoDB COMMENT='版本化的私有学生认证材料';

-- Legacy references are tracked for retention and deletion, never eligible for preview.
INSERT INTO student_verification_evidence
    (evidence_id, tenant_id, verification_id, evidence_version, staging_object_key, status, upload_expires_at, purge_after)
SELECT id, tenant_id, id, 0, evidence_object_key, 'LEGACY', UTC_TIMESTAMP(6),
       DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 1095 DAY)
FROM student_verification WHERE evidence_object_key IS NOT NULL;

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES ('student_verification_evidence','TENANT_OWNED','tenant_id',NULL,0,'staging_object_key,sealed_object_key',
        NULL,NULL,'identity','V194__verification_evidence_versions.sql');
