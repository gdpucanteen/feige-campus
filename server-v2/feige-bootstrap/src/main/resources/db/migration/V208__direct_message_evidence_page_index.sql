-- Tenant-scoped keyset replay for order conversation evidence.
ALTER TABLE direct_message
    ADD KEY idx_message_evidence_page (tenant_id, conversation_id, created_at, id),
    ALGORITHM=INPLACE, LOCK=NONE;
