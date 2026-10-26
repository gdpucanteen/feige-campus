-- V107: 底部导航配置（小程序自定义底栏管控）——把两端硬编码的五槽底栏（weapp
-- custom-tab-bar / H5 app.ts 的 DEFAULT_NAV）变成管理端可配置：config_json 保存
-- 全局样式（backgroundColor/color/selectedColor/height）+ 槽位列表（items ≤ 5，
-- 每项 label/图标(内置键或 media:<uuid>)/选中图标/图标尺寸/颜色/跳转路径/凸起/红点），
-- version 乐观锁 + 变更理由必填（复刻论坛设置中心范式，见 V52）。
--
-- v1 是全局单行（GLOBAL）：所有租户共享一份底部导航；租户层叠等解析链二期。
-- 图标引用媒体对象只存 mediaId（不存短时效签名 URL），由小程序启动时批量换签。
CREATE TABLE nav_config (
    id            BIGINT       NOT NULL,
    config_json   JSON         NOT NULL,
    version       BIGINT       NOT NULL,
    reason        VARCHAR(200) NULL,
    updated_by    VARCHAR(64)  NULL,
    updated_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id)
) ENGINE = InnoDB COMMENT 'GLOBAL 底部导航配置（单行，items≤5 + 全局样式）';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('nav_config', 'GLOBAL', NULL, NULL, 0, NULL,
     NULL, '平台级单行设置，无学校归属', 'platform', 'V107__nav_config.sql');
