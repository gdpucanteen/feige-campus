-- 商品审核决定申诉：每个驳回/违规下架决定仅受理一案；提交、裁决和媒体引用均为追加事实。
CREATE TABLE secondhand_listing_appeal (
    id                BINARY(16)     NOT NULL,
    tenant_id         BIGINT         NOT NULL,
    listing_id        BINARY(16)     NOT NULL,
    source_review_id  BINARY(16)     NOT NULL,
    seller_id         BINARY(16)     NOT NULL,
    submission_text   VARCHAR(2000)  NOT NULL,
    submitted_at      DATETIME(6)    NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_listing_appeal_source (tenant_id, source_review_id),
    KEY idx_listing_appeal_listing (tenant_id, listing_id, submitted_at, id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append_only：商品审核决定申诉提交事实';

CREATE TABLE secondhand_listing_appeal_decision (
    id                        BINARY(16)    NOT NULL,
    tenant_id                 BIGINT        NOT NULL,
    appeal_id                 BINARY(16)    NOT NULL,
    reviewer_id               BINARY(16)    NOT NULL,
    outcome                   VARCHAR(16)   NOT NULL COMMENT 'UPHELD/OVERTURNED',
    reason                    VARCHAR(500)  NOT NULL,
    decided_at                DATETIME(6)   NOT NULL,
    expected_listing_version  BIGINT        NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_listing_appeal_decision_once (tenant_id, appeal_id),
    KEY idx_listing_appeal_decision_time (tenant_id, decided_at, id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append_only：商品申诉终局裁决事实';

CREATE TABLE secondhand_listing_appeal_media (
    tenant_id  BIGINT       NOT NULL,
    appeal_id  BINARY(16)   NOT NULL,
    media_id   BINARY(16)   NOT NULL,
    position   SMALLINT     NOT NULL,
    PRIMARY KEY (tenant_id, appeal_id, media_id),
    UNIQUE KEY uk_listing_appeal_media_position (tenant_id, appeal_id, position),
    KEY idx_listing_appeal_media_media (media_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append_only：申诉证据媒体引用';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_listing_appeal', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V269__secondhand_listing_appeal.sql'),
    ('secondhand_listing_appeal_decision', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V269__secondhand_listing_appeal.sql'),
    ('secondhand_listing_appeal_media', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V269__secondhand_listing_appeal.sql');
