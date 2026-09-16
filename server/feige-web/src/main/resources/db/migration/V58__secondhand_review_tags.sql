-- V58: 二手评价交易标签（闲鱼式点选标签：出货快/描述相符/好说话等）
-- 标签以逗号分隔存入既有双向评价内容字段旁的独立列，便于卖家名片聚合展示。
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bbs_second_hand_order'
      AND COLUMN_NAME = 'order_buyer_review_tags');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_second_hand_order` ADD COLUMN `order_buyer_review_tags` VARCHAR(200) NULL COMMENT ''买家评价交易标签(逗号分隔)'' AFTER `order_buyer_review_time`',
    'SELECT ''order_buyer_review_tags already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bbs_second_hand_order'
      AND COLUMN_NAME = 'order_seller_review_tags');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_second_hand_order` ADD COLUMN `order_seller_review_tags` VARCHAR(200) NULL COMMENT ''卖家评价交易标签(逗号分隔)'' AFTER `order_seller_review_time`',
    'SELECT ''order_seller_review_tags already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
