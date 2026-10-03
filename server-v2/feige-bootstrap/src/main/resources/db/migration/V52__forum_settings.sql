-- V52: 论坛设置中心（论坛执行计划 B5）——把散落在 SocialOperationSettings /
-- ContentPolicyConfiguration 两个参数对象里的 13 个运行阈值（评论/回复页大小、折叠阈值、
-- 撤回窗口、缓存 TTL、摘要长度……）变成管理端可配置：settings_json 覆盖注册表默认值，
-- version 乐观锁 + 变更理由必填（复刻二手域设置中心范式）。
--
-- v1 是全局单行（GLOBAL）：所有租户共享一份阈值；租户层叠（租户覆盖平台默认）等
-- 解析链二期，先把"配置驱动的地基"立起来。
CREATE TABLE forum_setting (
    id            BIGINT       NOT NULL,
    settings_json JSON         NOT NULL,
    version       BIGINT       NOT NULL,
    reason        VARCHAR(200) NULL,
    updated_by    VARCHAR(64)  NULL,
    updated_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id)
) ENGINE = InnoDB COMMENT 'GLOBAL 论坛运行设置（单行，settings_json 覆盖注册表默认）';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('forum_setting', 'GLOBAL', NULL, NULL, 0, NULL,
     NULL, '平台级单行设置，无学校归属', 'platform', 'V52__forum_settings.sql');
