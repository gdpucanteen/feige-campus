-- Each RUNNING claim owns one unique lease; completed downloads point at that claim's artifact.
-- Legacy DONE rows keep NULL artifact_key and continue to use the pre-V30 job-level key.
ALTER TABLE admin_export_job
    ADD COLUMN lease_token VARCHAR(36) NULL COMMENT 'RUNNING lease UUID; CAS fence against stale workers',
    ADD COLUMN artifact_key VARCHAR(255) NULL COMMENT 'Immutable key of the winning DONE artifact';
