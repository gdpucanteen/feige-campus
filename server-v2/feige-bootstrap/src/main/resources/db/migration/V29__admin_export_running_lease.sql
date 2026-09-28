-- Export workers must reclaim by RUNNING lease age, not by queue creation age.
ALTER TABLE admin_export_job
    ADD COLUMN running_at DATETIME(6) NULL
        COMMENT '进入 RUNNING 状态的时间；仅用于租约回收，不表示任务创建或完成时间';

-- Preserve the only safe approximation for rows that were already RUNNING before V29.
UPDATE admin_export_job
SET running_at = created_at
WHERE state = 'RUNNING' AND running_at IS NULL;

CREATE INDEX idx_export_running_lease ON admin_export_job (state, running_at);
