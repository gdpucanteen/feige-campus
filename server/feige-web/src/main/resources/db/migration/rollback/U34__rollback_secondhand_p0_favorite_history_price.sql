-- =====================================================
-- U34: V34 回滚 — 二手模块 P0 能力补齐
-- 对应迁移: V34__secondhand_p0_favorite_history_price_arbitration.sql
-- 内容:
--   ① 删除 bbs_secondhand_favorite / bbs_secondhand_view_history（新表）
--   ② 删除 bbs_second_hand_order 的 origin_price / negotiable / refund_evidence 列
--   ③ 删除 idx_secondhand_kind_state_cost 索引
-- 注意:
--   回滚将丢失收藏/浏览历史数据与已填写的划线原价/议价标签/退款凭证，
--   仅在确认无需保留数据时执行。
-- 幂等性: 删除前经 information_schema 检查，可重复执行。
-- =====================================================

-- ===== ① 删除新表 =====
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_secondhand_favorite');
SET @sql = IF(@tbl_exists > 0,
    'DROP TABLE `bbs_secondhand_favorite`',
    'SELECT ''bbs_secondhand_favorite not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_secondhand_view_history');
SET @sql = IF(@tbl_exists > 0,
    'DROP TABLE `bbs_secondhand_view_history`',
    'SELECT ''bbs_secondhand_view_history not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② 删除补充列 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND COLUMN_NAME = 'origin_price');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_second_hand_order` DROP COLUMN `origin_price`',
    'SELECT ''origin_price column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND COLUMN_NAME = 'negotiable');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_second_hand_order` DROP COLUMN `negotiable`',
    'SELECT ''negotiable column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND COLUMN_NAME = 'refund_evidence');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_second_hand_order` DROP COLUMN `refund_evidence`',
    'SELECT ''refund_evidence column not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ③ 删除相似推荐索引 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order'
      AND INDEX_NAME = 'idx_secondhand_kind_state_cost');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_second_hand_order` DROP INDEX `idx_secondhand_kind_state_cost`',
    'SELECT ''idx_secondhand_kind_state_cost not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
