DROP INDEX IF EXISTS idx_pay_transfer_batch_detail ON bbs_pay_record;
ALTER TABLE bbs_pay_record DROP COLUMN IF EXISTS transferBatchNum;
