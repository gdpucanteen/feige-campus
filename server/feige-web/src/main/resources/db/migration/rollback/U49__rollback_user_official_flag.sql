-- U49: 回滚官方账号标识（V49）
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bbs_user'
      AND COLUMN_NAME = 'isOfficial');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_user` DROP COLUMN `isOfficial`',
    'SELECT ''isOfficial column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
