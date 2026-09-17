-- =====================================================
-- V57: 用户隐私开关补齐（Taro↔后台功能一致性审计）
-- 背景:
--   小程序端「主页隐藏开关」与「禁止被关注开关」长期调用
--   PUT /v1/user/homepage-view、PUT /v1/user/ban-follow 两个不存在的端点
--   （用户切换必 404，toast 报"设置失败"）；且小程序把 User.homepageView
--   （访问计数器）误读为可见性标志（homepageView===0 判定为"已隐藏"，
--   新用户从未被访问即永远显示"主页已隐藏"）。
--   本次补齐真实字段与端点，计数器语义（homepageView）保持不变。
-- 内容:
--   ① bbs_user 新增 noHomepageView（0=主页公开, 1=主页隐藏, 默认 0）
--   ② bbs_user 新增 banFollow（0=允许被关注, 1=禁止被关注, 默认 0）
--   端点在 UserController（PUT /v1/user/homepage-view、PUT /v1/user/ban-follow），
--   关注创建在 focusService.follow 前置校验目标用户 banFollow。
-- 幂等性: 添加前经 information_schema 守卫，可重复执行。
-- =====================================================

-- ===== ① noHomepageView — 主页隐藏开关 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'noHomepageView');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_user` ADD COLUMN `noHomepageView` TINYINT NOT NULL DEFAULT 0 COMMENT ''主页隐藏开关: 0=公开, 1=隐藏''',
    'SELECT ''noHomepageView column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② banFollow — 禁止被关注开关 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND COLUMN_NAME = 'banFollow');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_user` ADD COLUMN `banFollow` TINYINT NOT NULL DEFAULT 0 COMMENT ''禁止被关注开关: 0=允许, 1=禁止''',
    'SELECT ''banFollow column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
