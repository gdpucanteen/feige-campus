-- =====================================================
-- V37: 活动签到核销码（防用户自签）— 对标 pm-social-errand.md P0-7
-- 背景: 此前活动签到是用户自己在 sign-up 页点按钮调 /check-in（无任何主办方
--       核销环节），用户可在活动开始前提前自签，防作弊缺失。
-- 内容: bbs_signupinfo 幂等补列:
--   ① verify_code     CHAR(6)  — 签到核销码（6位数字，报名成功时服务端
--       SecureRandom 生成；唯一性按 (activityId, userId) 维度天然隔离，
--       服务层生成时额外做活动内去重重试，保证同活动内基本不撞码）
--   ② checked_in_time DATETIME — 签到/核销时间（原 state=1 无时间戳，
--       组织者按码核销与本人带码签到均回写该列）
--   ③ idx_signupinfo_activity_code(activityId, verify_code) — 组织者按码核销查询
-- 存量数据: 不做批量回填（随机码批量 UPDATE 需逐行生成，迁移内不可为）。
--   存量报名记录 verify_code 为 NULL，由服务层在"查询我的报名"时懒生成回写；
--   未回写前这些记录保持原签到行为（无需核销码可直接 /check-in）。
-- 幂等性: 补列/补索引经 information_schema 检查后用 PREPARE/EXECUTE 执行
--         （V32/V34 同款模式），可重复执行。
-- 回滚: rollback/U37__rollback_activity_verify_code.sql
-- =====================================================

-- ===== ① bbs_signupinfo.verify_code — 签到核销码 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_signupinfo' AND COLUMN_NAME = 'verify_code');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_signupinfo` ADD COLUMN `verify_code` CHAR(6) DEFAULT NULL COMMENT ''签到核销码(6位数字, 报名成功生成, 仅本人可见)'' AFTER `state`',
    'SELECT ''verify_code column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② bbs_signupinfo.checked_in_time — 签到/核销时间 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_signupinfo' AND COLUMN_NAME = 'checked_in_time');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_signupinfo` ADD COLUMN `checked_in_time` DATETIME DEFAULT NULL COMMENT ''签到/核销时间(state=1时回写)'' AFTER `verify_code`',
    'SELECT ''checked_in_time column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ③ 组织者按码核销查询索引 (activityId, verify_code) =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_signupinfo'
      AND INDEX_NAME = 'idx_signupinfo_activity_code');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_signupinfo` ADD INDEX `idx_signupinfo_activity_code` (`activityId`, `verify_code`)',
    'SELECT ''idx_signupinfo_activity_code already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- =====================================================
-- 说明:
-- 1. verify_code 为 CHAR(6) 而非 VARCHAR: 定长 6 位数字（含前导 0，如 "012345"）。
-- 2. 不加 DB 唯一约束: 唯一性仅在"活动内"语义成立（跨活动允许同码），且存量
--    NULL 行不受影响；活动内去重由服务层生成时重试保证，撞码为可接受的极端
--    兜底（按码核销取最早一条待核销记录）。
-- 3. 核销状态沿用 state: 0=已报名 1=已签到 2=已取消，未新增状态值。
-- =====================================================
