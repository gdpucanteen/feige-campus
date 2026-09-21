-- 迁移排练夹具：租户 200 的合法授权（证明行级隔离）
INSERT INTO tenant_membership (id, tenant_id, account_id, role, granted_at)
VALUES (X'a1000000000000000000000000000020', 200, X'019ca6b1dc0077c7967e2e72e8757d65', 'STUDENT', UTC_TIMESTAMP(6));
