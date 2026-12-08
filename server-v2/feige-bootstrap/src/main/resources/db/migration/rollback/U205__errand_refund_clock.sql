ALTER TABLE errand_refund_clock ADD CONSTRAINT ck_u205_empty CHECK (tenant_id IS NULL);
DROP TABLE IF EXISTS `errand_refund_clock`;
DELETE FROM schema_catalog WHERE table_name='errand_refund_clock';
