-- V46: Persist the user's UI locale preference.
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bbs_user'
      AND COLUMN_NAME = 'locale');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_user` ADD COLUMN `locale` VARCHAR(10) DEFAULT ''zh-CN'' COMMENT ''UI locale preference'' AFTER `homepageView`',
    'SELECT ''locale column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
