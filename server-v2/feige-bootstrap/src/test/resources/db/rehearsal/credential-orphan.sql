-- 迁移排练夹具：指向不存在账号的凭据，必须被 fk_credential_account 拒绝
INSERT INTO credential (account_id, id, kind, digest, identifier_ciphertext, identifier_hmac, rotated_at)
VALUES (X'dead0000000000000000000000000001', X'c10000000000000000000000000000ff', 'PASSWORD', X'00', X'00', '00000000000000000000000000000000000000000000000000000000000000ff', UTC_TIMESTAMP(6));
