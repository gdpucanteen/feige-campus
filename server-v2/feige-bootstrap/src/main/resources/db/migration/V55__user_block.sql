-- V55: 用户拉黑（DM 作用域 v1）——双向静默：任一方拉黑对方，双向 DM 禁发
-- （DirectMessageApplicationService.send 的守卫在任何写之前拒绝，65_006 USER_BLOCKED）。
-- 内容 feed 过滤（拉黑后互相看不到帖子）不在本批：涉及全部列出口的候选谓词，单独批次。
--
-- 表语义：USER_OWNED 关系事实（owner = blocker_id，查询一律按 blocker 收窄）；
-- (tenant_id, blocker_id, blocked_id) 唯一——重复拉黑由 1062 翻译为幂等空操作；
-- 不能拉黑自己由聚合构造期校验兜住，表层唯一键不表达。

CREATE TABLE user_block (
    id          BINARY(16)  NOT NULL,
    tenant_id   BIGINT      NOT NULL,
    blocker_id  BINARY(16)  NOT NULL COMMENT '发起拉黑的一方（本表归属主体）',
    blocked_id  BINARY(16)  NOT NULL COMMENT '被拉黑的一方',
    created_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_block_pair (tenant_id, blocker_id, blocked_id),
    KEY idx_user_block_blocker (tenant_id, blocker_id, created_at)
) ENGINE = InnoDB COMMENT 'USER_OWNED：用户拉黑关系（DM 双向静默）；解除 = 删除行';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('user_block', 'USER_OWNED', NULL, 'blocker_id', 0, NULL,
     NULL, 'tenant_id 表达关系归属，查询一律按 blocker_id 收窄', 'social',
     'V55__user_block.sql');
