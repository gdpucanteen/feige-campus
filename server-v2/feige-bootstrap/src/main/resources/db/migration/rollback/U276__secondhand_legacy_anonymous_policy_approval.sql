ALTER TABLE secondhand_legacy_policy_approval
    ADD CONSTRAINT chk_legacy_policy_approval_empty CHECK (id IS NULL) ENFORCED;
DROP TABLE IF EXISTS `secondhand_legacy_policy_approval`;
DELETE FROM schema_catalog WHERE table_name = 'secondhand_legacy_policy_approval';
