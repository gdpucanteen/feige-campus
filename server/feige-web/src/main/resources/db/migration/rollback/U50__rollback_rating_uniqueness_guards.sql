-- U50: 回滚 V50（DIMC-06 评价域唯一索引）— 仅恢复索引结构至 V50 前形态
--
-- 回滚内容:
--   1) 守卫删除 bbs_ratinglike 唯一索引 uk_ratinglike_rating_user，
--      并守卫恢复 V42 基线的普通索引 idx_rating_user(rating_id,user_id)；
--   2) 守卫删除 bbs_user_rating 唯一索引 uk_user_rating_object_user
--      （V50 未删除该表任何既有索引，无需恢复）。
--
-- 不可逆项（无需还原、不影响功能正确性）:
--   - 存量重复行收敛（保留最新一行）: 回滚唯一索引后如再次并发仍可能产生重复行；
--   - like_count 对账: 回写后即为事实源口径。
--
-- 幂等性: 全部 DROP/ADD 均以 information_schema 存在性为前提（V38~V49 回滚同款模式）。

-- ===== 1) bbs_ratinglike: 删唯一索引 + 恢复原普通索引 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_ratinglike' AND INDEX_NAME = 'uk_ratinglike_rating_user');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_ratinglike` DROP INDEX `uk_ratinglike_rating_user`',
    'SELECT ''uk_ratinglike_rating_user not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_ratinglike' AND INDEX_NAME = 'idx_rating_user');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_ratinglike` ADD KEY `idx_rating_user` (`rating_id`, `user_id`)',
    'SELECT ''idx_rating_user already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== 2) bbs_user_rating: 删唯一索引 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user_rating' AND INDEX_NAME = 'uk_user_rating_object_user');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_user_rating` DROP INDEX `uk_user_rating_object_user`',
    'SELECT ''uk_user_rating_object_user not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
