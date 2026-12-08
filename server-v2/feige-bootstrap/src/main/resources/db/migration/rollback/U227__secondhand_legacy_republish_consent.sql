-- Preserve historical author-consent evidence once written.
ALTER TABLE `secondhand_legacy_republish_consent`
    ADD CONSTRAINT chk_secondhand_legacy_republish_consent_empty CHECK (tenant_id IS NULL) ENFORCED;
DROP TABLE IF EXISTS `secondhand_legacy_republish_consent`;
DELETE FROM schema_catalog WHERE table_name = 'secondhand_legacy_republish_consent';
