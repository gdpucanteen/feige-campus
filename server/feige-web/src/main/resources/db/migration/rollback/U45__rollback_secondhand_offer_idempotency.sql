-- U45: Roll back the persisted secondhand offer acceptance state.
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bbs_second_hand_chat'
      AND COLUMN_NAME = 'offerState');
SET @sql = IF(@col_exists = 1,
    'ALTER TABLE `bbs_second_hand_chat` DROP COLUMN `offerState`',
    'SELECT ''offerState column does not exist'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
