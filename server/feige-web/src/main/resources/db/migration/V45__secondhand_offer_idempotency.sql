-- V45: Persist secondhand offer acceptance state for idempotent processing.
-- 0=pending, 1=accepted. This is deliberately separate from readState/state.
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bbs_second_hand_chat'
      AND COLUMN_NAME = 'offerState');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_second_hand_chat` ADD COLUMN `offerState` TINYINT NOT NULL DEFAULT 0 COMMENT ''Offer processing state: 0=pending, 1=accepted'' AFTER `readState`',
    'SELECT ''offerState column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
