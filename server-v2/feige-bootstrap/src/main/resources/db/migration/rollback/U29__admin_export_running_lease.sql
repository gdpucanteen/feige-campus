DROP INDEX idx_export_running_lease ON admin_export_job;
ALTER TABLE admin_export_job DROP COLUMN running_at;
