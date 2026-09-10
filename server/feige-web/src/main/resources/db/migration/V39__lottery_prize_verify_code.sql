-- =====================================================
-- V41: 抽奖中奖记录领奖核销码 — 对标 pm-social-errand.md P1-10（自动开奖 + 领奖核销）
-- 背景: 此前中奖仅在 bbs_lottery_participant 标记 is_winner=1，无领奖凭证与
--       核销环节（pm-social-errand.md 1.5 "奖品发放/核销" 评级 ❌）。
-- 内容: bbs_lottery_participant 幂等补列:
--   ① verify_code  CHAR(6)  — 领奖核销码（6位数字，开奖时服务端 SecureRandom
--       生成；唯一性按 (lotteryId, userId) 维度天然隔离，服务层生成时额外做
--       抽奖内去重重试，保证同抽奖内基本不撞码）
--   ② claimed_time DATETIME — 领奖核销时间（prize_claimed 0→1 时回写，
--       CAS 防重复核销；prize_claimed 列语义: 0=未领取 1=已领取）
--   ③ idx_lottery_participant_verify_code(lottery_id, verify_code) — 创建者
--       /管理员按码核销查询
-- 存量数据: 不做批量回填（随机码批量 UPDATE 需逐行生成，迁移内不可为）。
--   迁移前已开奖的中奖记录 verify_code 为 NULL，服务层在"查询我的中奖结果"
--   时懒生成回写（对齐 V37 活动核销码的存量兜底模式）。
-- 幂等性: 补列/补索引经 information_schema 检查后用 PREPARE/EXECUTE 执行
--         （V37 同款模式），可重复执行。
-- 回滚: rollback/U41__rollback_lottery_prize_verify_code.sql
-- =====================================================

-- ===== ① bbs_lottery_participant.verify_code — 领奖核销码 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'verify_code');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_lottery_participant` ADD COLUMN `verify_code` CHAR(6) DEFAULT NULL COMMENT ''领奖核销码(6位数字, 开奖时生成, 仅中奖者本人可见)'' AFTER `win_time`',
    'SELECT ''verify_code column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② bbs_lottery_participant.claimed_time — 领奖核销时间 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'claimed_time');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_lottery_participant` ADD COLUMN `claimed_time` DATETIME DEFAULT NULL COMMENT ''领奖核销时间(prize_claimed=1时回写)'' AFTER `verify_code`',
    'SELECT ''claimed_time column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ③ 按码核销查询索引 (lottery_id, verify_code) =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant'
      AND INDEX_NAME = 'idx_lottery_participant_verify_code');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_lottery_participant` ADD INDEX `idx_lottery_participant_verify_code` (`lottery_id`, `verify_code`)',
    'SELECT ''idx_lottery_participant_verify_code already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- =====================================================
-- 说明:
-- 1. verify_code 为 CHAR(6) 而非 VARCHAR: 定长 6 位数字（含前导 0，如 "012345"），
--    与 V37 活动签到核销码同构。
-- 2. 不加 DB 唯一约束: 唯一性仅在"抽奖内"语义成立（跨抽奖允许同码），且存量
--    NULL 行不受影响；抽奖内去重由服务层生成时重试保证，撞码为可接受的极端
--    兜底（按码核销时码与记录逐条比对，不命中即拒绝）。
-- 3. 领取状态沿用既有 prize_claimed 列（实体 LotteryParticipant.prizeClaimed
--    早有映射但此前无写入方）: 0=未领取 1=已领取，未新增状态值。
-- 4. 表由 V13 建表（uk_lottery_participant 同文件），Flyway 路径下表必然存在，
--    故与 V37 一致不做表存在性守卫。
-- =====================================================
