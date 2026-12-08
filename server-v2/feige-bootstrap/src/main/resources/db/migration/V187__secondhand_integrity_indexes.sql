-- 信用事件显式区分待应用/已应用；存量事件在旧实现中已完成计分，升级时必须保持已完成，
-- 否则同一 dedupeKey 重投会被再次计分。新事件插入时 applied_at 为 NULL，与分值 CAS 同事务收口。
ALTER TABLE `secondhand_credit_event`
    ADD COLUMN `applied_at` DATETIME(6) NULL AFTER `created_at`;

UPDATE `secondhand_credit_event`
SET `applied_at` = `created_at`
WHERE `applied_at` IS NULL;

-- 足迹查询固定为 (tenant_id,user_id,last_at DESC,id DESC)；普通升序索引可由 MySQL 反向扫描。
ALTER TABLE `browse_history`
    ADD KEY `idx_browse_tenant_user_last_id` (`tenant_id`, `user_id`, `last_at`, `id`);
