CREATE TABLE secondhand_order_conversation_link (
    tenant_id BIGINT NOT NULL,
    order_id BINARY(16) NOT NULL,
    conversation_id BINARY(16) NOT NULL,
    listing_id BINARY(16) NOT NULL,
    linked_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, order_id),
    KEY idx_secondhand_order_conversation_conversation (tenant_id, conversation_id, linked_at),
    KEY idx_secondhand_order_conversation_listing (tenant_id, listing_id, linked_at)
) ENGINE=InnoDB COMMENT='TENANT_OWNED immutable mapping of secondhand orders to product conversations';

-- Backfill only exact, current product-scoped conversations. Legacy mixed conversations have
-- listing_id NULL after V207 and are intentionally excluded because their messages are ambiguous.
INSERT IGNORE INTO secondhand_order_conversation_link
    (tenant_id, order_id, conversation_id, listing_id, linked_at)
SELECT o.tenant_id, o.id, c.id, o.listing_id, UTC_TIMESTAMP(6)
FROM secondhand_order o
JOIN conversation c
  ON c.tenant_id = o.tenant_id
 AND c.listing_id = o.listing_id
 AND ((c.participant_a = o.buyer_id AND c.participant_b = o.seller_id)
   OR (c.participant_a = o.seller_id AND c.participant_b = o.buyer_id));

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_order_conversation_link', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V218__secondhand_order_conversation_link.sql');
