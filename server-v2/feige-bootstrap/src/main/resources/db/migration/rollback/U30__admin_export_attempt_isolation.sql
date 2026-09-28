-- Only after all active V30 workers have drained and exports have expired.
ALTER TABLE admin_export_job
    DROP COLUMN artifact_key,
    DROP COLUMN lease_token;
