-- 校园专题可选提醒：订阅事实、开始事件快照与逐收件人 durable dispatch。
CREATE TABLE secondhand_campaign_subscription (
    tenant_id       BIGINT        NOT NULL,
    campaign_key    VARCHAR(32)   NOT NULL,
    recipient_id    BINARY(16)    NOT NULL,
    subscribed_at   DATETIME(6)   NOT NULL,
    cancelled_at    DATETIME(6)   NULL,
    PRIMARY KEY (tenant_id, campaign_key, recipient_id),
    KEY idx_campaign_subscription_active (tenant_id, campaign_key, cancelled_at, recipient_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：学生校园专题可选提醒订阅';

CREATE TABLE secondhand_campaign_start_outbox (
    id              BINARY(16)    NOT NULL,
    tenant_id       BIGINT        NOT NULL,
    campaign_key    VARCHAR(32)   NOT NULL,
    campaign_title  VARCHAR(64)   NOT NULL,
    starts_at       DATETIME(6)   NOT NULL,
    ends_at         DATETIME(6)   NOT NULL,
    revision        BIGINT        NOT NULL,
    state           VARCHAR(16)   NOT NULL COMMENT 'PENDING/EXPANDED/SKIPPED',
    available_at    DATETIME(6)   NOT NULL,
    lease_until     DATETIME(6)   NULL,
    created_at      DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_campaign_start_occurrence (tenant_id, campaign_key, starts_at, revision),
    KEY idx_campaign_start_due (state, available_at, lease_until, id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append-only schedule snapshot for campaign start reminder';

CREATE TABLE secondhand_campaign_start_delivery (
    id              BINARY(16)    NOT NULL,
    occurrence_id   BINARY(16)    NOT NULL,
    tenant_id       BIGINT        NOT NULL,
    campaign_key    VARCHAR(32)   NOT NULL,
    recipient_id    BINARY(16)    NOT NULL,
    state           VARCHAR(16)   NOT NULL COMMENT 'PENDING/SENT/SKIPPED',
    attempts        INT           NOT NULL DEFAULT 0,
    available_at    DATETIME(6)   NOT NULL,
    lease_until     DATETIME(6)   NULL,
    created_at      DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_campaign_start_recipient (occurrence_id, recipient_id),
    KEY idx_campaign_start_delivery_due (state, available_at, lease_until, id),
    KEY idx_campaign_start_delivery_scope (tenant_id, campaign_key, recipient_id, state)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED durable per-recipient campaign notification dispatch';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_campaign_subscription', 'TENANT_OWNED', 'tenant_id', 'recipient_id', 0, NULL,
     NULL, NULL, 'commerce', 'V270__secondhand_campaign_reminder.sql'),
    ('secondhand_campaign_start_outbox', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V270__secondhand_campaign_reminder.sql'),
    ('secondhand_campaign_start_delivery', 'TENANT_OWNED', 'tenant_id', 'recipient_id', 0, NULL,
     NULL, NULL, 'commerce', 'V270__secondhand_campaign_reminder.sql');
