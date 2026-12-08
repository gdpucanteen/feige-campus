-- Adding the old unique constraint must fail before any evidence is removed if histories now share a number.
ALTER TABLE student_verification ADD UNIQUE KEY uk_verification_number_legacy (tenant_id, student_number_hmac);
DELETE FROM schema_catalog WHERE table_name='student_verification_evidence';
DROP TABLE IF EXISTS `student_verification_evidence`;
ALTER TABLE student_verification
    DROP INDEX uk_verification_number,
    RENAME INDEX uk_verification_number_legacy TO uk_verification_number,
    DROP INDEX uk_verification_school_id,
    DROP COLUMN occupied_student_number,
    DROP COLUMN reviewed_evidence_version,
    DROP COLUMN current_evidence_version,
    DROP COLUMN latest_evidence_version,
    DROP COLUMN evidence_progress;
