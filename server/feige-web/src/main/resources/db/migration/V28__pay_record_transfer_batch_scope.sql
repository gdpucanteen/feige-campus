-- Bind WeChat transfer callbacks to both the batch and detail identifiers.
-- Historical withdrawal rows are backfilled from their deterministic batch number below.
SET @has_transfer_batch_num := (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'bbs_pay_record' AND column_name = 'transferBatchNum'
);
SET @ddl := IF(@has_transfer_batch_num = 0,
    'ALTER TABLE bbs_pay_record ADD COLUMN transferBatchNum VARCHAR(64) DEFAULT NULL COMMENT ''微信转账批次号'' AFTER refundNum',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- Existing withdrawals used the detail number as their durable identifier. Their batch
-- number is deterministic (BATCH_<detail>), so backfill it before callbacks become strict.
UPDATE bbs_pay_record
SET transferBatchNum = CONCAT('BATCH_', refundNum)
WHERE orderType = 'WITHDRAW'
  AND transferBatchNum IS NULL
  AND refundNum IS NOT NULL
  AND refundNum NOT LIKE '[%';

SET @has_index := (
    SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'bbs_pay_record' AND index_name = 'idx_pay_transfer_batch_detail'
);
SET @ddl_index := IF(@has_index = 0,
    'CREATE INDEX idx_pay_transfer_batch_detail ON bbs_pay_record (transferBatchNum, refundNum)',
    'SELECT 1');
PREPARE stmt_index FROM @ddl_index;
EXECUTE stmt_index;
DEALLOCATE PREPARE stmt_index;
