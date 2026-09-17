-- U58: 回滚二手评价交易标签（V58）
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bbs_second_hand_order'
      AND COLUMN_NAME = 'order_buyer_review_tags');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_second_hand_order` DROP COLUMN `order_buyer_review_tags`',
    'SELECT ''order_buyer_review_tags not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bbs_second_hand_order'
      AND COLUMN_NAME = 'order_seller_review_tags');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `bbs_second_hand_order` DROP COLUMN `order_seller_review_tags`',
    'SELECT ''order_seller_review_tags not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
