-- 迁移排练夹具：租户隔离探针用的账号（固定 UUID，BINARY(16) 用 X'' 字面量）
INSERT INTO account (id, display_name, created_at, updated_at)
VALUES (X'019ca6b1dc0077c7967e2e72e8757d65', 'rehearsal-tenant', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));
