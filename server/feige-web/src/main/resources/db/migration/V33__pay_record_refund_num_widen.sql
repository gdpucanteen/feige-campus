-- =====================================================
-- V33: D3-03 修复 — bbs_pay_record.refundNum 列宽扩容
-- 背景: refundNum 原为 VARCHAR(64)，仅能容纳单笔退款单号。
--   部分退款流程已改为 JSON 数组追加存储（[{"no":"<orderNum>_R1","amount":"x"},...]），
--   单条条目约 44-46 字符，第二笔部分退款拼接后约 92 字符必然超宽，
--   UPDATE 报 "Data too long" 导致本地事务回滚——而微信侧退款已受理：
--   钱包扣减/可退额度随事务回退、退款单号未落库，形成套现与双退窗口。
-- 修复: 扩到 VARCHAR(512)（约可容纳 10 笔部分退款明细），
--   代码侧 refundWithOrderNum 另有长度预检+降级存储（仅存最新一笔，序号保持最大）双保险。
-- 幂等性: 经 information_schema 检查当前列宽后决定是否执行（V32 同款模式），可重复执行。
-- =====================================================

SET @col_len = (SELECT CHARACTER_MAXIMUM_LENGTH FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_pay_record' AND COLUMN_NAME = 'refundNum');

SET @sql = IF(@col_len IS NULL OR @col_len < 512,
    'ALTER TABLE `bbs_pay_record` MODIFY COLUMN `refundNum` VARCHAR(512) DEFAULT NULL COMMENT ''退款单号(JSON数组, 支持多笔部分退款)''',
    'SELECT ''refundNum already widened to 512'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
