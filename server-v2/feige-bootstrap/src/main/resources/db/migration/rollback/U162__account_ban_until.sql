-- V162 回滚：移除限时封禁到期列与索引。
-- 注意：回滚后限时封禁的到期时刻无法保留；若仍有 DISABLED 账号，解封只能走管理端人工操作。

ALTER TABLE account
    DROP KEY idx_account_banned_until,
    DROP COLUMN banned_until;
