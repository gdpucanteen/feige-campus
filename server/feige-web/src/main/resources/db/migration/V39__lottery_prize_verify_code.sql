-- =====================================================
-- V39: 抽奖中奖记录领奖核销码 + 实体声明列补齐 — 对标 pm-social-errand.md P1-10（自动开奖 + 领奖核销）
-- 背景: 此前中奖仅在 bbs_lottery_participant 标记 is_winner=1，无领奖凭证与
--       核销环节（pm-social-errand.md 1.5 "奖品发放/核销" 评级 ❌）。
--       ⚠ 列缺口（v7-r1 审计 V7-R1-1）: bbs_lottery_participant 由 V13 建表时
--       仅 4 列（id/lottery_id/user_id/create_time），实体 LotteryParticipant
--       声明的其余列在全部 DDL 路径中均未创建（V3 的 deleted 补列带"表存在性"
--       守卫，全新库执行到 V3 时该表尚不存在而被跳过，之后无任何迁移补齐）。
--       本迁移一并守卫补齐，否则全新空库上：本迁移的 AFTER/UPDATE 引用、开奖
--       CAS（is_winner/win_time）、核销 CAS（prize_claimed）、实体全列 SELECT
--       均会报 Unknown column（部署期/运行期双重故障）。
-- 内容: bbs_lottery_participant 幂等补列（全部经 information_schema 守卫 +
--       PREPARE/EXECUTE 执行，V37 同款模式，可重复执行；ADD 一律不带 AFTER
--       子句，不依赖列序）:
--   ① 实体声明缺失列 9 列: content_id / school_id / is_winner / prize_id /
--        prize_level / prize_claimed / participate_time / win_time / deleted
--        （列名与 LotteryParticipant 的 @TableField 逐一对应，由
--        V39LotteryVerifyCodeMigrationTest 守卫，新增实体字段须同步本迁移）
--   ② verify_code  CHAR(6)  — 领奖核销码（6位数字，开奖时服务端 SecureRandom
--       生成；唯一性按 (lotteryId, userId) 维度天然隔离，服务层生成时抽奖内
--       查重重试，并发撞码由 ④ 唯一索引拦截并触发换码重试）
--   ③ claimed_time DATETIME — 领奖核销时间（prize_claimed 0→1 时回写，
--       CAS 防重复核销；prize_claimed 列语义: 0=未领取 1=已领取，NULL 视为
--       未领取兼容存量）
--   ④ uk_lottery_participant_verify_code(lottery_id, verify_code) — 按码核销
--       查询 + 抽奖内撞码 DB 级兜底（MySQL 唯一索引允许多 NULL，存量/未中奖
--       行不受影响）；若曾执行过旧版 V39 的非唯一 idx_lottery_participant_verify_code
--       则先守卫删除，避免遗留双索引
-- 存量数据: 不做批量回填（随机码批量 UPDATE 需逐行生成，迁移内不可为）。
--   迁移前已开奖的中奖记录 verify_code 为 NULL，服务层在"查询我的中奖结果"
--   时懒生成回写（对齐 V37 活动核销码的存量兜底模式）。
-- 回滚: rollback/U39__rollback_lottery_prize_verify_code.sql
-- 注: 已执行过旧版 V39 的环境，因本文件原地改写 checksum 变化，升级前需
--   flyway:repair（对齐 v6-r1 V6 修复先例，见 docs/operations/DATABASE-MIGRATIONS.md）。
-- =====================================================

-- ===== ① 实体声明缺失列补齐（全新库 V13 仅建 4 列；列名对齐 LotteryParticipant @TableField） =====

-- 1/9 content_id — 关联帖子ID（参与时自活动回填）
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'content_id');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_lottery_participant` ADD COLUMN `content_id` VARCHAR(32) DEFAULT NULL COMMENT ''关联帖子ID''',
    'SELECT ''content_id column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2/9 school_id — 租户隔离维度
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'school_id');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_lottery_participant` ADD COLUMN `school_id` INT DEFAULT 0 COMMENT ''学校ID''',
    'SELECT ''school_id column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3/9 is_winner — 中奖标记（开奖 CAS/查询依赖）
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'is_winner');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_lottery_participant` ADD COLUMN `is_winner` TINYINT DEFAULT 0 COMMENT ''是否中奖: 0否 1是''',
    'SELECT ''is_winner column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 4/9 prize_id — 中奖奖品ID
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'prize_id');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_lottery_participant` ADD COLUMN `prize_id` VARCHAR(32) DEFAULT NULL COMMENT ''中奖奖品ID''',
    'SELECT ''prize_id column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 5/9 prize_level — 中奖奖品等级
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'prize_level');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_lottery_participant` ADD COLUMN `prize_level` INT DEFAULT NULL COMMENT ''中奖奖品等级''',
    'SELECT ''prize_level column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 6/9 prize_claimed — 领奖状态（核销 CAS: 0/NULL→1）
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'prize_claimed');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_lottery_participant` ADD COLUMN `prize_claimed` TINYINT DEFAULT 0 COMMENT ''领奖状态: 0=未领取 1=已领取(NULL视为未领取)''',
    'SELECT ''prize_claimed column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 7/9 participate_time — 参与时间（实体 fill=INSERT 回填；create_time 保留 V13 默认语义）
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'participate_time');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_lottery_participant` ADD COLUMN `participate_time` DATETIME DEFAULT NULL COMMENT ''参与时间''',
    'SELECT ''participate_time column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 8/9 win_time — 中奖时间（开奖批量标记回写）
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'win_time');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_lottery_participant` ADD COLUMN `win_time` DATETIME DEFAULT NULL COMMENT ''中奖时间''',
    'SELECT ''win_time column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 9/9 deleted — 逻辑删除（V3 补列因"表存在性"守卫在全新库被跳过，此处兜底；
--   @TableLogic 使实体查询自动追加 deleted=0，缺列时任何 SELECT 均报错）
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_lottery_participant` ADD COLUMN `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
    'SELECT ''deleted column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② bbs_lottery_participant.verify_code — 领奖核销码 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'verify_code');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_lottery_participant` ADD COLUMN `verify_code` CHAR(6) DEFAULT NULL COMMENT ''领奖核销码(6位数字, 开奖时生成, 仅中奖者本人可见)''',
    'SELECT ''verify_code column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ③ bbs_lottery_participant.claimed_time — 领奖核销时间 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'claimed_time');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_lottery_participant` ADD COLUMN `claimed_time` DATETIME DEFAULT NULL COMMENT ''领奖核销时间(prize_claimed=1时回写)''',
    'SELECT ''claimed_time column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ④ (lottery_id, verify_code) 唯一索引 — 按码核销查询 + 撞码 DB 级兜底 =====
-- 旧版 V39 的非唯一 idx_lottery_participant_verify_code（若存在）先守卫删除
SET @legacy_idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant'
      AND INDEX_NAME = 'idx_lottery_participant_verify_code');
SET @sql = IF(@legacy_idx_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP INDEX `idx_lottery_participant_verify_code`',
    'SELECT ''legacy idx_lottery_participant_verify_code not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant'
      AND INDEX_NAME = 'uk_lottery_participant_verify_code');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_lottery_participant` ADD UNIQUE KEY `uk_lottery_participant_verify_code` (`lottery_id`, `verify_code`)',
    'SELECT ''uk_lottery_participant_verify_code already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- =====================================================
-- 说明:
-- 1. verify_code 为 CHAR(6) 而非 VARCHAR: 定长 6 位数字（含前导 0，如 "012345"），
--    与 V37 活动签到核销码同构。
-- 2. 唯一性口径: 唯一索引建在 (lottery_id, verify_code) 上——跨抽奖允许同码，
--    同抽奖内由服务层查重重试 + 本唯一索引双保险；MySQL 唯一索引对 NULL 不去重，
--    存量无码行/未中奖行不受影响。并发撞码时 UPDATE 抛 DuplicateKey，服务层
--    换码重试（见 LotteryServiceImpl#writeVerifyCodeWithRetry）。
-- 3. 领取状态列 prize_claimed 由本迁移补齐（实体 LotteryParticipant.prizeClaimed
--    此前仅有映射、无任何 DDL 出处）: 0=未领取 1=已领取，存量 NULL 视为未领取，
--    未新增状态值。
-- 4. 表由 V13 建表（uk_lottery_participant 同文件），Flyway 路径下表必然存在，
--    故与 V37 一致只做列/索引守卫、不做表存在性守卫。
-- =====================================================
