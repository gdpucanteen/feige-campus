-- =====================================================
-- U36: V36 回滚 — 组局付费真代收 + 二手发货单号
-- 对应迁移: V36__party_paid_join_and_secondhand_delivery.sql
-- 内容:
--   删除 bbs_second_hand_order 的 delivery_no / delivered_time 列。
--   组付真代收无 DDL 变更（支付状态在 bbs_pay_record，回滚代码即可），
--   如需彻底关闭付费组局，回滚应用代码后将 bbs_party.price 置 0（可选，不在本脚本执行）。
-- 注意:
--   回滚将丢失已填写的运单号与发货时间，仅在确认无需保留数据时执行。
-- 幂等性: 删除前经 information_schema 检查，可重复执行。
-- =====================================================

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND COLUMN_NAME = 'delivery_no');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_second_hand_order` DROP COLUMN `delivery_no`',
    'SELECT ''delivery_no column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND COLUMN_NAME = 'delivered_time');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_second_hand_order` DROP COLUMN `delivered_time`',
    'SELECT ''delivered_time column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
