-- =====================================================================================
-- V45 二手闲置用户 360° 档案的访问审计（执行文档 §1.4/§4.6：后台查看实名档案必须
-- 按角色授权、业务理由和访问审计执行；不提供整档案导出）。
--
-- 设计事实：
--   * 档案本体是聚合查询（认证快照 + 商品/订单统计 + 信用分），不落库、不建宽表——
--     落库就成了一份会过期的抄本，与真源漂移；
--   * "谁、在何时、看了谁、为什么" 落 append-only 审计行，与 operation_audit 双轨：
--     本表按 (subject) 维度可查"这个人被谁看过"，operation_audit 按操作者维度留强操作痕；
--   * 理由必填（契约 minLength 2，与 AdminAuditService 口径一致），不提供无理由查看。
-- =====================================================================================

CREATE TABLE secondhand_user_profile_access (
    id         BINARY(16)   NOT NULL,
    tenant_id  BIGINT       NOT NULL,
    viewer_id  BINARY(16)   NOT NULL COMMENT '查看人（管理员）',
    subject_id BINARY(16)   NOT NULL COMMENT '被查看的用户',
    reason     VARCHAR(200) NOT NULL COMMENT '业务理由（审计必填）',
    viewed_at  DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_profile_access_subject (tenant_id, subject_id, viewed_at),
    KEY idx_profile_access_viewer (tenant_id, viewer_id, viewed_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append_only：二手用户档案访问审计，查看即留痕';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_user_profile_access', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V45__secondhand_user_profile_access.sql');
