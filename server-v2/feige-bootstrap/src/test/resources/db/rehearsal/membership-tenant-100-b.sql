-- 迁移排练夹具：与 100-a 相同的 (tenant_id, account_id, role)、不同 id，必须被 uk_membership 拒绝
INSERT INTO tenant_membership (id, tenant_id, account_id, role, granted_at)
VALUES (X'a1000000000000000000000000000011', 100, X'019ca6b1dc0077c7967e2e72e8757d65', 'STUDENT', UTC_TIMESTAMP(6));
