-- Rollback V187：先移除新索引，再移除事件完成状态列。
ALTER TABLE `browse_history`
    DROP KEY `idx_browse_tenant_user_last_id`;

ALTER TABLE `secondhand_credit_event`
    DROP COLUMN `applied_at`;
