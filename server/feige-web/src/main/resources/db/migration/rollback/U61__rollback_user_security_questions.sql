-- =====================================================
-- U61: V61 回滚 — 管理员密保问题字段
-- 对应迁移: V61__user_security_questions.sql
-- 内容:
--   删除 bbs_user 的 secQuestion1 / secAnswer1 / secQuestion2 / secAnswer2
-- 注意:
--   回滚后配套版本代码（密保设置/忘记密码密保校验）将报 Unknown column，
--   必须与 V61 对应版本的代码回滚配套执行；删除即重置为未设置密保状态。
-- 幂等性: 删除前经 information_schema 检查，可重复执行。
-- =====================================================

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'secQuestion1');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_user` DROP COLUMN `secQuestion1`',
    'SELECT ''secQuestion1 column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'secAnswer1');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_user` DROP COLUMN `secAnswer1`',
    'SELECT ''secAnswer1 column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'secQuestion2');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_user` DROP COLUMN `secQuestion2`',
    'SELECT ''secQuestion2 column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'secAnswer2');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_user` DROP COLUMN `secAnswer2`',
    'SELECT ''secAnswer2 column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
