-- Rollback V61：移除结算命令队列的领取租约三列及其领取索引（D-FA-033）。
-- 回退后 claimPending 的租约谓词引用的列不存在——必须连同代码回退到裸 SELECT 版本。
ALTER TABLE commerce_settlement_command DROP INDEX idx_settlement_cmd_due;
ALTER TABLE commerce_settlement_command
    DROP COLUMN attempts,
    DROP COLUMN lease_until,
    DROP COLUMN lease_owner;
