-- Preserve retry receipts once any caller has relied on them.
ALTER TABLE `errand_urge_receipt`
    ADD CONSTRAINT chk_errand_urge_receipt_empty CHECK (tenant_id IS NULL) ENFORCED;
DROP TABLE IF EXISTS `errand_urge_receipt`;
DELETE FROM schema_catalog WHERE table_name = 'errand_urge_receipt';
