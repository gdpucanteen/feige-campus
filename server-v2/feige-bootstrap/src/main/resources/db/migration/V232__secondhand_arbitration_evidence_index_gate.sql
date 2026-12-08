-- Existing encrypted documents need application-level backfill before media deletion is safe.
ALTER TABLE secondhand_order_arbitration
    ADD COLUMN evidence_media_index_complete BOOLEAN NOT NULL DEFAULT 0,
    ADD KEY idx_sh_arbitration_evidence_index_gate (tenant_id, evidence_media_index_complete);
