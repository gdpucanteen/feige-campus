-- Preserve immutable audit evidence: rollback is refused if any overdue action was recorded.
ALTER TABLE `legacy_content_overdue_audit`
    ADD CONSTRAINT chk_legacy_overdue_audit_empty CHECK (tenant_id IS NULL) ENFORCED;

DROP TABLE IF EXISTS legacy_content_overdue_audit;
DELETE FROM schema_catalog WHERE table_name = 'legacy_content_overdue_audit';
