-- Evidence references are immutable; refuse rollback after any reference was recorded.
ALTER TABLE secondhand_arbitration_evidence_media
    ADD CONSTRAINT chk_sh_arbitration_evidence_empty CHECK (tenant_id IS NULL) ENFORCED;

DROP TABLE IF EXISTS secondhand_arbitration_evidence_media;
DELETE FROM schema_catalog WHERE table_name = 'secondhand_arbitration_evidence_media';
