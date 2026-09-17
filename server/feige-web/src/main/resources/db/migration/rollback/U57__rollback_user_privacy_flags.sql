-- =====================================================
-- U57: V57 回滚 — 用户隐私开关（noHomepageView / banFollow）
-- 对应迁移: V57__user_privacy_flags.sql
-- 内容:
--   ① 删除 bbs_user.noHomepageView（主页隐藏开关）
--   ② 删除 bbs_user.banFollow（禁止被关注开关）
-- 注意:
--   回滚删除列后，配套版本的 UserController 端点（PUT /homepage-view、
--   PUT /ban-follow）与关注前置校验将报 Unknown column——
--   本回滚必须与 V40 对应版本的代码回滚配套执行。
--   两列均为用户自选隐私偏好，删除即重置为默认公开/允许关注。
-- 幂等性: 删除前经 information_schema 检查，可重复执行。
-- =====================================================

-- ===== ① 删除 noHomepageView =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'noHomepageView');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_user` DROP COLUMN `noHomepageView`',
    'SELECT ''noHomepageView column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② 删除 banFollow =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'banFollow');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_user` DROP COLUMN `banFollow`',
    'SELECT ''banFollow column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
