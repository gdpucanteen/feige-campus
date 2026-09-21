-- 迁移排练夹具：tenant_id 为 NULL 的授权，必须被 NOT NULL 约束拒绝
INSERT INTO tenant_membership (id, tenant_id, account_id, role, granted_at)
VALUES (X'a1000000000000000000000000000001', NULL, X'019ca6b1dc0077c7967e2e72e8757d65', 'STUDENT', UTC_TIMESTAMP(6));
