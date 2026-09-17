-- U48: 回滚用户信用分（V48）
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bbs_user'
      AND COLUMN_NAME = 'creditScore');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_user` DROP COLUMN `creditScore`',
    'SELECT ''creditScore column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
