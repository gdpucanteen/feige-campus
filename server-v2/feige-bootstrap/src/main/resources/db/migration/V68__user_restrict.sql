-- V68: 用户限制关系（Threads restrict 同型的 DM 作用域 v1）。
--
-- 与 V55 user_block 同构：单行关系事实，解除 = 删除行（可逆关系，不追加历史）。
-- 语义（只宣称 DM 收件方向，不做站内全域效果）：
--   restrictor 限制 restricted 后，restricted 发出的私信——
--   不进 restrictor 的收件箱（scope 过滤剔除）、不自动接受请求态、不产生推送通知；
--   对方全程无感知。守卫执行点在 DirectMessageApplicationService 发送链与
--   JooqConversationRepository 列表过滤（EXISTS 子查询，不复制关系事实）。
CREATE TABLE user_restrict (
    id            BINARY(16)  NOT NULL,
    tenant_id     BIGINT      NOT NULL,
    restrictor_id BINARY(16)  NOT NULL COMMENT '发起限制的一方（本表归属主体）',
    restricted_id BINARY(16)  NOT NULL COMMENT '被限制的一方',
    created_at    DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_restrict_pair (tenant_id, restrictor_id, restricted_id),
    KEY idx_user_restrict_restrictor (tenant_id, restrictor_id, created_at)
) ENGINE = InnoDB COMMENT 'USER_OWNED：用户限制关系（DM 收件方向过滤）；解除 = 删除行';

-- 分类口径同 V58 对 user_block 的订正：唯一键 (tenant_id, restrictor_id, restricted_id) 以
-- tenant_id 起头，查询一律带租户谓词收窄 → TENANT_OWNED（不沿用 V55 当时的 USER_OWNED 误登记）。
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('user_restrict', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'social',
     'V68__user_restrict.sql');
