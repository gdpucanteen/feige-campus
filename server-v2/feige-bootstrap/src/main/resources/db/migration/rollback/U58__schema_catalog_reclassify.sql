-- Rollback V58：恢复 user_block / wechat_binding 的 USER_OWNED 登记（恢复 V55/V56 原行）。
-- 仅登记行回滚，无物理结构变化。
UPDATE schema_catalog
SET classification = 'USER_OWNED',
    owner_column = CASE table_name WHEN 'user_block' THEN 'blocker_id' ELSE 'account_id' END,
    tenant_column = NULL,
    tenant_nullable_reason = NULL
WHERE table_name IN ('user_block', 'wechat_binding');
