-- V34 rollback: remove the arbitration index only. Reintroducing duplicate
-- rows would be destructive, so rollback never restores deleted data.

SET @idx_exists = (
    SELECT COUNT(DISTINCT INDEX_NAME)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'ai_message'
      AND INDEX_NAME = 'uk_ai_message_usage_record'
);
SET @sql = IF(
    @idx_exists > 0,
    'ALTER TABLE `ai_message` DROP INDEX `uk_ai_message_usage_record`',
    'SELECT ''uk_ai_message_usage_record does not exist'' AS info'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
