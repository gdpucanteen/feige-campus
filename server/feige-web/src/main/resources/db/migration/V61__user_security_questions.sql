-- =====================================================
-- V61: 管理员密保问题（忘记密码免短信改造）
-- 背景:
--   忘记密码流程由「短信验证码」改为「手机号 + 图形验证码 + 密保问题」。
--   管理员在登录后于 设置→安全配置 自助设置两道密保问题；
--   答案 BCrypt 哈希存储（与密码同强度），验证走常量时间比较。
-- 内容:
--   ① bbs_user 新增 secQuestion1 / secQuestion2（问题明文，用于忘记密码时展示）
--   ② bbs_user 新增 secAnswer1 / secAnswer2（答案 BCrypt 哈希，永不回传前端）
-- 幂等性: 添加前经 information_schema 守卫，可重复执行。
-- =====================================================

-- ===== ① secQuestion1 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'secQuestion1');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_user` ADD COLUMN `secQuestion1` VARCHAR(255) NULL DEFAULT NULL COMMENT ''密保问题1''',
    'SELECT ''secQuestion1 column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② secAnswer1 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'secAnswer1');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_user` ADD COLUMN `secAnswer1` VARCHAR(100) NULL DEFAULT NULL COMMENT ''密保答案1(BCrypt哈希)''',
    'SELECT ''secAnswer1 column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ③ secQuestion2 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'secQuestion2');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_user` ADD COLUMN `secQuestion2` VARCHAR(255) NULL DEFAULT NULL COMMENT ''密保问题2''',
    'SELECT ''secQuestion2 column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ④ secAnswer2 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'secAnswer2');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_user` ADD COLUMN `secAnswer2` VARCHAR(100) NULL DEFAULT NULL COMMENT ''密保答案2(BCrypt哈希)''',
    'SELECT ''secAnswer2 column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
