-- V160: 原生页皮肤（page_skin_config）——把"原生 Vue 页面"的页面级设计令牌也纳入
-- 管理端可配置：config_json = {"skins": {"<pageKey>": {"bg": "#ffffff", ...}}}，
-- 端上按当前路由 pageKey 命中的令牌写成 CSS 变量（weapp 走 page-meta page-style，
-- H5 写 documentElement），覆盖 design-tokens 的缺省值；保存后下一次拉取即生效。
--
-- 存储范式与 V107 nav_config 完全一致：GLOBAL 单行 + version 乐观锁 + reason 必填 +
-- updated_by/updated_at 自留审计。页面级皮肤是平台级运营配置，不做租户层叠。
CREATE TABLE page_skin_config (
    id            BIGINT       NOT NULL,
    config_json   JSON         NOT NULL,
    version       BIGINT       NOT NULL,
    reason        VARCHAR(200) NULL,
    updated_by    VARCHAR(64)  NULL,
    updated_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id)
) ENGINE = InnoDB COMMENT 'GLOBAL 原生页皮肤配置（单行，pageKey → CSS 令牌覆盖）';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('page_skin_config', 'GLOBAL', NULL, NULL, 0, NULL,
     NULL, '平台级单行设置，无学校归属', 'platform', 'V160__page_skin_config.sql');
