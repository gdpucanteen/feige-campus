-- U7: 回滚 V7__pay_record_order_type_and_indexes.sql
-- 回滚: 移除 pay_record.orderType、secondhand 索引、party_join 唯一约束
-- 【v6-r1 修复（V6-R1-2, P1）前置于本文件】原 `DROP INDEX IF EXISTS ... ON ...` /
-- `DROP COLUMN IF EXISTS` 为 MariaDB 专属语法，MySQL 8.4 不支持；现改写为
-- information_schema 探测 + PREPARE/EXECUTE 幂等守卫（对齐 U38）。

-- uk_party_user
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_party_join' AND INDEX_NAME = 'uk_party_user');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_party_join` DROP INDEX `uk_party_user`',
    'SELECT ''uk_party_user not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- idx_secondhand_publisher_state
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND INDEX_NAME = 'idx_secondhand_publisher_state');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_second_hand_order` DROP INDEX `idx_secondhand_publisher_state`',
    'SELECT ''idx_secondhand_publisher_state not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_pay_record.orderType
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_pay_record' AND COLUMN_NAME = 'orderType');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_pay_record` DROP COLUMN `orderType`',
    'SELECT ''bbs_pay_record.orderType not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
