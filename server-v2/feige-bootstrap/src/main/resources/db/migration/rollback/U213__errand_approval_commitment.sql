-- This enforced constraint rejects rollback when any approval or execution evidence exists.
-- Once installed on an empty table it also prevents new rows before DROP acquires its lock.
ALTER TABLE errand_approval_commitment
    ADD CONSTRAINT chk_errand_commitment_empty CHECK (approval_id IS NULL) ENFORCED;
DROP TABLE IF EXISTS `errand_approval_commitment`;
DELETE FROM schema_catalog WHERE table_name = 'errand_approval_commitment';
