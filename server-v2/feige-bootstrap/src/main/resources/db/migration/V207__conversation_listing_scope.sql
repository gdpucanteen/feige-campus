-- Old pair-level threads may contain forum messages and consultations for several listings.
-- Preserve the last known link for audit, then keep all unverifiable messages in the ordinary thread.
INSERT IGNORE INTO conversation_listing_link (tenant_id, conversation_id, listing_id, created_at)
SELECT tenant_id, id, listing_id, UTC_TIMESTAMP(6)
FROM conversation
WHERE listing_id IS NOT NULL;

UPDATE conversation SET listing_id = NULL WHERE listing_id IS NOT NULL;

-- New consultations have one immutable listing scope per pair/listing.
ALTER TABLE conversation
    DROP INDEX uk_conversation_pair,
    ADD COLUMN scope_listing_id BINARY(16)
        GENERATED ALWAYS AS (COALESCE(listing_id, X'00000000000000000000000000000000')) STORED,
    ADD UNIQUE KEY uk_conversation_pair_scope
        (tenant_id, participant_a, participant_b, scope_listing_id);
