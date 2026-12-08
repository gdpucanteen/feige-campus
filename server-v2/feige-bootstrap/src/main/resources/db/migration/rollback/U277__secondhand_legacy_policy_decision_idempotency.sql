ALTER TABLE secondhand_legacy_policy_approval
    ADD CONSTRAINT chk_legacy_policy_decision_idempotency_empty CHECK (decision_key_hash IS NULL) ENFORCED;

ALTER TABLE secondhand_legacy_policy_approval
    DROP INDEX uk_legacy_policy_decision_idempotency,
    DROP CHECK chk_legacy_policy_decision_idempotency,
    DROP CHECK chk_legacy_policy_decision_idempotency_empty,
    DROP COLUMN decision_fingerprint,
    DROP COLUMN decision_key_hash;
