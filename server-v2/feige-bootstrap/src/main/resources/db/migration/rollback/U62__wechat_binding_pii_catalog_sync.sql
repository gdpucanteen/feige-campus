-- Rollback V62：恢复 wechat_binding 的 pii 登记为 V56 原形状（phone）。
-- 仅当连 U59 一起回滚（恢复 phone 列）时本回滚才有意义；只回本迁移会留下
-- "登记 phone 但实表无列"的同样不一致（方向相反）。
UPDATE schema_catalog SET pii_columns = 'phone' WHERE table_name = 'wechat_binding';
