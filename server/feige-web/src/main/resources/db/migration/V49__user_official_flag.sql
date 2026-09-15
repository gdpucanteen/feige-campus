-- V49: 官方账号标识（教务/社团/院系官方发帖打标）
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bbs_user'
      AND COLUMN_NAME = 'isOfficial');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_user` ADD COLUMN `isOfficial` TINYINT NOT NULL DEFAULT 0 COMMENT ''官方账号(1=教务/社团/院系官方)'' AFTER `creditScore`',
    'SELECT ''isOfficial column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
