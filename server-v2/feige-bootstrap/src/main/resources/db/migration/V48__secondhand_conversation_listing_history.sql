-- V48: 二手商品咨询会话的历史绑定表（append-only，支持同一会话多次商品咨询与审计追溯）。
CREATE TABLE conversation_listing_link (
    tenant_id       BIGINT       NOT NULL,
    conversation_id BINARY(16)  NOT NULL,
    listing_id      BINARY(16)  NOT NULL,
    created_at      DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, conversation_id, listing_id),
    KEY idx_conversation_listing_link_listing (tenant_id, listing_id, created_at),
    KEY idx_conversation_listing_link_conversation (tenant_id, conversation_id, created_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append-only 二手咨询会话历史绑定';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('conversation_listing_link', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'social', 'V48__secondhand_conversation_listing_history.sql');
