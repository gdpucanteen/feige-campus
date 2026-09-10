-- =====================================================
-- U39: V39 回滚 — 抽奖中奖记录领奖核销码 + 实体声明列补齐
-- 对应迁移: V39__lottery_prize_verify_code.sql
-- 内容:
--   ① 删除 uk_lottery_participant_verify_code 唯一索引
--      （及旧版 V39 可能遗留的 idx_lottery_participant_verify_code，幂等）
--   ② 删除 bbs_lottery_participant 由 V39 补齐的全部 11 列:
--      verify_code / claimed_time
--      + 实体声明缺失列 content_id / school_id / is_winner / prize_id /
--        prize_level / prize_claimed / participate_time / win_time / deleted
-- 注意:
--   回滚将丢失已签发的领奖核销码与核销时间，核销功能随代码回滚一并下线
--   （旧代码不读写这两列，删除列不影响旧逻辑），仅在确认无需保留数据时执行。
--   ② 中 9 列实体声明列随 V39 一并删除后，开奖/核销代码（若未一并回滚）
--   将报 Unknown column——故本回滚必须与 V39 对应版本的代码回滚配套执行。
--   更早建库、V3 表存在时已补过 deleted 的环境，deleted 删除后逻辑删除过滤
--   失效——同样以配套回滚为前提。
-- 幂等性: 删除前经 information_schema 检查，可重复执行。
-- =====================================================

-- ===== ① 删除核销码索引（唯一 + 旧版非唯一，均守卫） =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant'
      AND INDEX_NAME = 'uk_lottery_participant_verify_code');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP INDEX `uk_lottery_participant_verify_code`',
    'SELECT ''uk_lottery_participant_verify_code not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant'
      AND INDEX_NAME = 'idx_lottery_participant_verify_code');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP INDEX `idx_lottery_participant_verify_code`',
    'SELECT ''idx_lottery_participant_verify_code not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② 删除 V39 补齐列（守卫式 DROP，可重复执行） =====

-- verify_code — 领奖核销码
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'verify_code');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP COLUMN `verify_code`',
    'SELECT ''verify_code column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- claimed_time — 领奖核销时间
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'claimed_time');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP COLUMN `claimed_time`',
    'SELECT ''claimed_time column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- prize_claimed — 领奖状态
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'prize_claimed');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP COLUMN `prize_claimed`',
    'SELECT ''prize_claimed column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- prize_level — 中奖奖品等级
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'prize_level');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP COLUMN `prize_level`',
    'SELECT ''prize_level column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- prize_id — 中奖奖品ID
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'prize_id');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP COLUMN `prize_id`',
    'SELECT ''prize_id column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- is_winner — 中奖标记
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'is_winner');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP COLUMN `is_winner`',
    'SELECT ''is_winner column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- win_time — 中奖时间
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'win_time');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP COLUMN `win_time`',
    'SELECT ''win_time column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- participate_time — 参与时间
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'participate_time');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP COLUMN `participate_time`',
    'SELECT ''participate_time column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- school_id — 租户隔离维度
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'school_id');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP COLUMN `school_id`',
    'SELECT ''school_id column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- content_id — 关联帖子ID
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'content_id');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP COLUMN `content_id`',
    'SELECT ''content_id column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- deleted — 逻辑删除（V3 表守卫跳过场景下由 V39 补齐）
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP COLUMN `deleted`',
    'SELECT ''deleted column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
