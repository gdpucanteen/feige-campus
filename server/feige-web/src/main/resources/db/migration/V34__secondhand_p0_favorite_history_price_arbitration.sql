-- =====================================================
-- V34: 二手模块 P0 能力补齐（对标 pm-secondhand.md P0-6/P0-8/P0-9 + 信息丰富度）
-- 内容:
--   ① 新表 bbs_secondhand_favorite — 收藏关系落库（P0-6）
--      背景: 收藏此前 Redis-only(30天TTL, SecondhandServiceImpl 旧 toggleFavorite)，
--      一个月后静默丢失。本表成为事实源，Redis 仅保留 favcount 计数缓存。
--      存量 Redis 收藏不迁移（量小、TTL 已大量过期，见交接说明）。
--   ② 新表 bbs_secondhand_view_history — 浏览历史落库（uk(user_id,item_id) 覆盖更新，
--      仅保留每用户对每商品的最近浏览时间）
--   ③ bbs_second_hand_order 补列（information_schema 幂等, V32/V33 同款模式）:
--        origin_price     DECIMAL(10,2) — 划线原价
--        negotiable       TINYINT       — 可小刀/议价标签 0=否 1=可议价
--        refund_evidence  VARCHAR(1024) — 退款凭证图片 URL JSON 数组（≤6张，仲裁列表透传）
--   ④ 相似推荐索引 idx_secondhand_kind_state_cost(order_kind, order_state, order_cost)
--      — 支撑"同分类+价格带±50%"SQL 推荐
-- 幂等性: 建表 CREATE TABLE IF NOT EXISTS；补列/补索引经 information_schema 检查后
--         用 PREPARE/EXECUTE 执行，可重复执行。
-- =====================================================

-- ===== ① bbs_secondhand_favorite — 收藏事实源（P0-6） =====
CREATE TABLE IF NOT EXISTS `bbs_secondhand_favorite` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(雪花)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '收藏用户ID',
    `item_id` VARCHAR(32) NOT NULL COMMENT '商品ID(bbs_second_hand_order.id)',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '收藏时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_secondhand_favorite_user_item` (`user_id`, `item_id`),
    KEY `idx_secondhand_favorite_item` (`item_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='二手商品收藏关系表';

-- 兜底: 若存量表缺唯一键（旧环境遗留），幂等补建；有重复数据则退化为普通索引需人工处理
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_secondhand_favorite'
      AND INDEX_NAME = 'uk_secondhand_favorite_user_item');
SET @dup_count = (SELECT COUNT(*) FROM (
    SELECT user_id, item_id FROM `bbs_secondhand_favorite`
    GROUP BY user_id, item_id HAVING COUNT(*) > 1 LIMIT 1) t);
SET @sql = IF(@idx_exists > 0,
    'SELECT ''uk_secondhand_favorite_user_item already exists'' AS info',
    IF(@dup_count = 0,
        'ALTER TABLE `bbs_secondhand_favorite` ADD UNIQUE KEY `uk_secondhand_favorite_user_item` (`user_id`, `item_id`)',
        'ALTER TABLE `bbs_secondhand_favorite` ADD INDEX `idx_secondhand_favorite_user_item` (`user_id`, `item_id`)'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② bbs_secondhand_view_history — 浏览历史（每用户×商品保留最近浏览时间） =====
CREATE TABLE IF NOT EXISTS `bbs_secondhand_view_history` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(雪花)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '浏览用户ID',
    `item_id` VARCHAR(32) NOT NULL COMMENT '商品ID(bbs_second_hand_order.id)',
    `view_time` DATETIME NOT NULL COMMENT '最近浏览时间(UPSERT覆盖更新)',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '首次浏览时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_secondhand_view_user_item` (`user_id`, `item_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='二手商品浏览历史表';

-- 兜底: 唯一键幂等补建（同上防御逻辑）
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_secondhand_view_history'
      AND INDEX_NAME = 'uk_secondhand_view_user_item');
SET @dup_count = (SELECT COUNT(*) FROM (
    SELECT user_id, item_id FROM `bbs_secondhand_view_history`
    GROUP BY user_id, item_id HAVING COUNT(*) > 1 LIMIT 1) t);
SET @sql = IF(@idx_exists > 0,
    'SELECT ''uk_secondhand_view_user_item already exists'' AS info',
    IF(@dup_count = 0,
        'ALTER TABLE `bbs_secondhand_view_history` ADD UNIQUE KEY `uk_secondhand_view_user_item` (`user_id`, `item_id`)',
        'ALTER TABLE `bbs_secondhand_view_history` ADD INDEX `idx_secondhand_view_user_item` (`user_id`, `item_id`)'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ③-1 bbs_second_hand_order.origin_price — 划线原价 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND COLUMN_NAME = 'origin_price');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_second_hand_order` ADD COLUMN `origin_price` DECIMAL(10,2) DEFAULT NULL COMMENT ''划线原价(展示用)'' AFTER `order_cost`',
    'SELECT ''origin_price column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ③-2 bbs_second_hand_order.negotiable — 可小刀/议价标签 =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND COLUMN_NAME = 'negotiable');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_second_hand_order` ADD COLUMN `negotiable` TINYINT DEFAULT 0 COMMENT ''可议价: 0=否 1=可小刀'' AFTER `origin_price`',
    'SELECT ''negotiable column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ③-3 bbs_second_hand_order.refund_evidence — 退款凭证图片(JSON数组, P0-8) =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND COLUMN_NAME = 'refund_evidence');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_second_hand_order` ADD COLUMN `refund_evidence` VARCHAR(1024) DEFAULT NULL COMMENT ''退款凭证图片URL(JSON数组, ≤6张)'' AFTER `appeal_time`',
    'SELECT ''refund_evidence column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ④ 相似推荐索引 — 同分类+在售+价格带查询 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order'
      AND INDEX_NAME = 'idx_secondhand_kind_state_cost');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_second_hand_order` ADD INDEX `idx_secondhand_kind_state_cost` (`order_kind`, `order_state`, `order_cost`)',
    'SELECT ''idx_secondhand_kind_state_cost already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- =====================================================
-- 说明:
-- 1. 存量 Redis 收藏(feige:secondhand:fav:*，TTL 30天)不迁移:
--    上线时大部分 key 已过期，剩余量小；用户重新收藏即写入本表。
--    上线后 Redis 仅为 favcount 计数缓存，丢失可由 DB count 重建。
-- 2. refund_evidence 上限 6 张 URL，应用层校验；URL 走既有 OSS 域名。
-- =====================================================
