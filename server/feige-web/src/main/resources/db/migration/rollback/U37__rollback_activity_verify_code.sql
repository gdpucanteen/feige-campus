-- =====================================================
-- U37: V37 回滚 — 活动签到核销码
-- 对应迁移: V37__activity_signup_verify_code.sql
-- 内容:
--   ① 删除 idx_signupinfo_activity_code 索引
--   ② 删除 bbs_signupinfo 的 checked_in_time / verify_code 列
-- 注意:
--   回滚将丢失已签发的核销码与签到时间，核销功能随代码回滚一并下线
--   （旧代码 /check-in 不校验核销码，删除列不影响旧逻辑），仅在确认无需
--   保留数据时执行。
-- 幂等性: 删除前经 information_schema 检查，可重复执行。
-- =====================================================

-- ===== ① 删除按码核销索引 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_signupinfo'
      AND INDEX_NAME = 'idx_signupinfo_activity_code');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_signupinfo` DROP INDEX `idx_signupinfo_activity_code`',
    'SELECT ''idx_signupinfo_activity_code not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② 删除补充列 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_signupinfo' AND COLUMN_NAME = 'checked_in_time');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_signupinfo` DROP COLUMN `checked_in_time`',
    'SELECT ''checked_in_time column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_signupinfo' AND COLUMN_NAME = 'verify_code');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_signupinfo` DROP COLUMN `verify_code`',
    'SELECT ''verify_code column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
