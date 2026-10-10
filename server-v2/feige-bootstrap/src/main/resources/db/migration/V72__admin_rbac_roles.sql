-- V72: 细粒度 RBAC —— 自定义角色、角色权限集、账号角色指派。
--
-- 模型（与既有 ActorRole 固定角色并存，不替换）：
--   admin_role             租户自建角色定义（内置角色的权限集在代码目录里，不入库）。
--   admin_role_permission  角色 → 权限键（键取自服务端固定目录 AdminPermissionCatalog）。
--   admin_account_role     账号 → 自定义角色指派（每租户每账号至多一条；指派即覆盖
--                          该账号在管理端的内置权限集，解除即回退）。
--
-- 强制点在 feige-web 的 AdminPermissionInterceptor（路径+方法 → 权限键注册表）；
-- 菜单可见性由 GET /auth/permissions 下发的有效键集合驱动。防提权不变量：
-- 角色的权限集必须是操作者本人有效权限的子集（应用层判，不在库约束）。

CREATE TABLE admin_role (
    id           BINARY(16)   NOT NULL,
    tenant_id    BIGINT       NOT NULL,
    name         VARCHAR(64)  NOT NULL COMMENT '本校角色名，唯一',
    description  VARCHAR(256) NULL,
    status       VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/DISABLED',
    created_by   BINARY(16)   NOT NULL,
    created_at   DATETIME(6)  NOT NULL,
    updated_at   DATETIME(6)  NOT NULL,
    version      BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_admin_role_tenant_name (tenant_id, name),
    KEY idx_admin_role_tenant (tenant_id, status)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：本校自定义角色（内置角色不入库，只读展示来自代码目录）';

CREATE TABLE admin_role_permission (
    role_id        BINARY(16)  NOT NULL,
    permission_key VARCHAR(64) NOT NULL COMMENT 'AdminPermissionCatalog 目录键；只允许追加不改名',
    PRIMARY KEY (role_id, permission_key)
) ENGINE = InnoDB COMMENT 'USER_OWNED：角色权限集（归属列 role_id；整组替换与应用层事务同界）';

CREATE TABLE admin_account_role (
    id          BINARY(16)   NOT NULL,
    tenant_id   BIGINT       NOT NULL COMMENT '目标账号归属租户（与角色租户一致，越权指派在应用层拒绝）',
    account_id  BINARY(16)   NOT NULL,
    role_id     BINARY(16)   NOT NULL,
    assigned_by BINARY(16)   NOT NULL,
    assigned_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_admin_account_role (tenant_id, account_id),
    KEY idx_admin_account_role_role (role_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：账号的自定义角色指派（一人一角色；null 语义=删除行回退内置）';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('admin_role', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'identity',
     'V72__admin_rbac_roles.sql'),
    ('admin_role_permission', 'USER_OWNED', NULL, 'role_id', 0, NULL,
     NULL, NULL, 'identity',
     'V72__admin_rbac_roles.sql'),
    ('admin_account_role', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'identity',
     'V72__admin_rbac_roles.sql');
