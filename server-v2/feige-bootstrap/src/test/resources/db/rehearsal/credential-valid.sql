-- 迁移排练夹具：账号存在后的合法凭据（与孤儿行同结构，仅 account_id/唯一键不同）
INSERT INTO credential (account_id, id, kind, digest, identifier_ciphertext, identifier_hmac, rotated_at)
VALUES (X'019ca6b1dc0077c7967e2e72e8757d66', X'c1000000000000000000000000000001', 'PASSWORD', X'00', X'00', '0000000000000000000000000000000000000000000000000000000000000001', UTC_TIMESTAMP(6));
