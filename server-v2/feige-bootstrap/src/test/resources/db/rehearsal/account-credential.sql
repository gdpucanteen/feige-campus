-- 迁移排练夹具：外键探针用的账号（固定 UUID）
INSERT INTO account (id, display_name, created_at, updated_at)
VALUES (X'019ca6b1dc0077c7967e2e72e8757d66', 'rehearsal-credential', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));
