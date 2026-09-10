-- =====================================================
-- U41: V41 回滚 — 抽奖中奖记录领奖核销码
-- 对应迁移: V41__lottery_prize_verify_code.sql
-- 内容:
--   ① 删除 idx_lottery_participant_verify_code 索引
--   ② 删除 bbs_lottery_participant 的 claimed_time / verify_code 列
-- 注意:
--   回滚将丢失已签发的领奖核销码与核销时间，核销功能随代码回滚一并下线
--   （旧代码不读写这两列，删除列不影响旧逻辑），仅在确认无需保留数据时执行。
--   prize_claimed 列为存量结构（非本迁移引入），不在回滚范围。
-- 幂等性: 删除前经 information_schema 检查，可重复执行。
-- =====================================================

-- ===== ① 删除按码核销索引 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant'
      AND INDEX_NAME = 'idx_lottery_participant_verify_code');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP INDEX `idx_lottery_participant_verify_code`',
    'SELECT ''idx_lottery_participant_verify_code not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② 删除补充列 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'claimed_time');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP COLUMN `claimed_time`',
    'SELECT ''claimed_time column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'verify_code');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_lottery_participant` DROP COLUMN `verify_code`',
    'SELECT ''verify_code column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
