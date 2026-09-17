-- V48: 用户信用分（治理护城河，Discourse 信任等级的简化实现）
-- 默认 80 分；区间: >=80 良好 / 50-79 观察(发帖先审后发) / <50 受限 / <20 禁止发帖
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bbs_user'
      AND COLUMN_NAME = 'creditScore');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_user` ADD COLUMN `creditScore` INT NOT NULL DEFAULT 80 COMMENT ''信用分(0-120), 联动发帖先审后发与禁发'' AFTER `scores`',
    'SELECT ''creditScore column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
