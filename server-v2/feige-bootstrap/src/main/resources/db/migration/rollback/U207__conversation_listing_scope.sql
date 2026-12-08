-- Restoring the old unique key fails closed if scoped conversations already exist.
ALTER TABLE conversation
    ADD UNIQUE KEY uk_conversation_pair (participant_a, participant_b),
    DROP INDEX uk_conversation_pair_scope,
    DROP COLUMN scope_listing_id;
