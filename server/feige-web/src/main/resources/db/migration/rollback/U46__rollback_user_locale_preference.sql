-- U46: Roll back the persisted user locale preference.
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bbs_user'
      AND COLUMN_NAME = 'locale');
SET @sql = IF(@col_exists = 1,
    'ALTER TABLE `bbs_user` DROP COLUMN `locale`',
    'SELECT ''locale column does not exist'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
