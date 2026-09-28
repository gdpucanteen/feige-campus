-- Legacy rows lack the original request and payer, so they cannot be safely retried with the same key.
ALTER TABLE ai_usage_record
    ADD COLUMN wallet_account_id BINARY(16) NULL COMMENT 'Wallet bound to the AI turn claim',
    ADD COLUMN request_fingerprint CHAR(64) NULL COMMENT 'SHA-256 of the canonical AI turn request';
