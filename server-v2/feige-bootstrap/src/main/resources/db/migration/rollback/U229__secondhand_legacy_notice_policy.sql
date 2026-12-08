-- U229: remove the per-school legacy anonymous content notice policy.
-- Preserve operator configuration: adding this impossible constraint fails before DROP when any school row exists.
ALTER TABLE `secondhand_legacy_notice_policy`
    ADD CONSTRAINT chk_secondhand_legacy_notice_policy_empty CHECK (tenant_id IS NULL) ENFORCED;
DROP TABLE IF EXISTS secondhand_legacy_notice_policy;
DELETE FROM schema_catalog WHERE table_name = 'secondhand_legacy_notice_policy';
