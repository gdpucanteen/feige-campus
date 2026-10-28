-- U122 回滚：移除结算失败原因列（V122）。
ALTER TABLE settlement_record
    DROP COLUMN failure_reason;
