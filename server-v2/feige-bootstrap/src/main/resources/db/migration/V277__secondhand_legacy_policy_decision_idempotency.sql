ALTER TABLE secondhand_legacy_policy_approval
    ADD COLUMN decision_key_hash CHAR(64) NULL AFTER decision_reason,
    ADD COLUMN decision_fingerprint CHAR(64) NULL AFTER decision_key_hash,
    ADD UNIQUE KEY uk_legacy_policy_decision_idempotency (tenant_id, decided_by, decision_key_hash),
    ADD CONSTRAINT chk_legacy_policy_decision_idempotency CHECK (
        (decision_key_hash IS NULL AND decision_fingerprint IS NULL)
        OR (decision_key_hash IS NOT NULL AND decision_fingerprint IS NOT NULL)
    );
