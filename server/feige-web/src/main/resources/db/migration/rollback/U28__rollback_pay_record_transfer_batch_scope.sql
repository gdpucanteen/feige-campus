-- =====================================================
-- U28: 回滚 V28__pay_record_transfer_batch_scope.sql
-- 移除 bbs_pay_record.transferBatchNum 列及其查询索引
-- 【v6-r1 修复（V6-R1-2, P1）前置于本文件】原 `DROP INDEX IF EXISTS ... ON ...` /
-- `DROP COLUMN IF EXISTS` 为 MariaDB 专属语法，MySQL 8.4 不支持；现改写为
-- information_schema 探测 + PREPARE/EXECUTE 幂等守卫（对齐 U38）。
-- =====================================================

-- idx_pay_transfer_batch_detail
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_pay_record' AND INDEX_NAME = 'idx_pay_transfer_batch_detail');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_pay_record` DROP INDEX `idx_pay_transfer_batch_detail`',
    'SELECT ''idx_pay_transfer_batch_detail not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_pay_record.transferBatchNum
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_pay_record' AND COLUMN_NAME = 'transferBatchNum');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_pay_record` DROP COLUMN `transferBatchNum`',
    'SELECT ''bbs_pay_record.transferBatchNum not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
