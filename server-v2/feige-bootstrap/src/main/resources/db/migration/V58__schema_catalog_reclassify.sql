-- V58: schema_catalog 登记订正（无 DDL）——user_block / wechat_binding 从 USER_OWNED 改登记 TENANT_OWNED。
--
-- 背景：V55/V56 登记时把两张表归为 USER_OWNED，但物理设计是明确的租户收窄事实——
--   user_block      的 uk_user_block_pair (tenant_id, blocker_id, blocked_id) 以 tenant_id 起头；
--   wechat_binding  的 tenant_id NOT NULL 且查询一律带租户；
-- check-schema-catalog 的 TENANT_OVERNARROW 规则据此判定：USER_OWNED（按主体归属、跨校随人走）
-- 不得带 NOT NULL tenant_id。与 conversation/direct_message（DM 域关系事实）同口径改归 TENANT_OWNED。
-- 订正的是登记行（数据），不是物理结构：迁移历史保持不可变，Flyway 校验和不受影响。

UPDATE schema_catalog
SET classification = 'TENANT_OWNED',
    owner_column = NULL,
    tenant_column = 'tenant_id',
    tenant_nullable_reason = NULL
WHERE table_name IN ('user_block', 'wechat_binding');
