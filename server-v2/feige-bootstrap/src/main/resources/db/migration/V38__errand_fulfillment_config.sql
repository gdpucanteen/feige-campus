-- V38__errand_fulfillment_config.sql
-- 跑腿履约配置中心（E08）：版本化的草稿/发布/回滚链。
--
-- 设计事实：
--   * 一行一个配置版本；发布不覆盖历史行——SUPERSEDED 保留完整 payload 供回滚与审计；
--   * DRAFT 不占发布版本号（version 恒 0），publish 时才分配 version = max(published)+1；
--   * "回滚" = 以历史行 payload 发布新版本（生成新的更大 version），不改写旧行；
--   * payload 十二格与 errand_order 的策略快照列一一对应（V37），发布行经
--     ErrandFulfillmentConfigService.publishedPolicy 成为新订单冻结快照的来源；
--   * checksum 是 payload 规范化串的 SHA-256，供对账（不是安全机制）。

CREATE TABLE errand_fulfillment_config (
    id                       BINARY(16)   NOT NULL,
    tenant_id                BIGINT       NOT NULL,
    version                  INT          NOT NULL DEFAULT 0 COMMENT '发布版本（每租户递增）；DRAFT 行恒 0',
    status                   VARCHAR(16)  NOT NULL COMMENT 'DRAFT/PUBLISHED/SUPERSEDED',
    pickup_evidence_req      VARCHAR(16)  NOT NULL COMMENT 'REQUIRED/OPTIONAL/DISABLED',
    pickup_evidence_min      INT          NOT NULL,
    pickup_evidence_max      INT          NOT NULL,
    delivery_evidence_req    VARCHAR(16)  NOT NULL,
    delivery_evidence_min    INT          NOT NULL,
    delivery_evidence_max    INT          NOT NULL,
    phone_visible_minutes    INT          NOT NULL,
    auto_complete_hours      INT          NOT NULL,
    receipt_code_max_attempts INT         NOT NULL,
    evidence_retention_days  INT          NOT NULL,
    post_sale_window_days    INT          NOT NULL,
    risk_exempt              TINYINT(1)   NOT NULL DEFAULT 0,
    change_reason            VARCHAR(500) NULL,
    created_by               BINARY(16)   NOT NULL,
    approved_by              BINARY(16)   NULL,
    checksum                 CHAR(64)     NULL COMMENT 'payload 规范化串的 SHA-256 hex',
    created_at               DATETIME(6)  NOT NULL,
    published_at             DATETIME(6)  NULL,
    updated_at               DATETIME(6)  NOT NULL,
    row_version              BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_config_tenant_version (tenant_id, version),
    KEY idx_config_tenant_status (tenant_id, status)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：跑腿履约配置版本链；发布生成新版本不覆盖历史行';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('errand_fulfillment_config', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V38__errand_fulfillment_config.sql');
