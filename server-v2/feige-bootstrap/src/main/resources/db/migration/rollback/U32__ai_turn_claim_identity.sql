-- Only use after stopping writers and accounting for claims created after V32.
ALTER TABLE ai_usage_record
    DROP COLUMN request_fingerprint,
    DROP COLUMN wallet_account_id;
