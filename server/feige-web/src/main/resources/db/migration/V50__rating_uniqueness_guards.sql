-- V50: DIMC-06 修复 — 评价域唯一索引补齐（dim-consistency D-1/D-2，
--      docs/operations/KNOWN-ISSUES-AND-OPS.md DIMC-06 / audit-findings/dim-consistency.md A-4/A-5 根因项）
--
-- 背景:
--   ① bbs_ratinglike 无 UNIQUE(rating_id,user_id) — RatingServiceImpl.likeRating/dislikeRating
--      的 DuplicateKeyException 兜底是死代码，并发双击插入两行 + like_count 双计，
--      后续 selectOne(ratingId,userId) 命中多行抛 TooManyResultsException 使该评价赞/踩接口永久 500；
--   ② bbs_user_rating 无 UNIQUE(object_id,user_id) — rate() 的唯一约束兜底（Bug#48）同样落空。
--
-- 内容:
--   1) bbs_ratinglike 存量 (rating_id,user_id) 重复行收敛: 自联删除保留最新一行（V30 同款）；
--   2) bbs_ratinglike 加唯一索引 uk_ratinglike_rating_user(rating_id,user_id)，
--      并守卫删除被其前缀完全覆盖的旧普通索引 idx_rating_user（避免冗余双索引）；
--   3) bbs_user_rating 存量 (object_id,user_id) 重复行收敛（保留最新一行）；
--   4) bbs_user_rating 加唯一索引 uk_user_rating_object_user(object_id,user_id)。
--      该表当前无"删评重评"入口（deleted 恒 0，不参与唯一键）；若未来开放删评重评，
--      需改为 (object_id,user_id,deleted)，见 KNOWN-ISSUES DIMC-06 备注；
--   5) like_count 一次性对账: 以 bbs_ratinglike(is_dislike=0) 行数为事实源回写
--      bbs_user_rating.like_count（修复 A-4 历史并发双计），仅更新不一致行。
--
-- 幂等性: 去重/对账语句天然幂等（重复执行无副作用）；DDL 全部经 information_schema
--          守卫 + PREPARE/EXECUTE（V38~V46 同款模式）。
-- 回滚:    rollback/U50__rollback_rating_uniqueness_guards.sql（仅回滚索引结构；
--          去重与 like_count 对账属数据修复，不可逆且回滚后不影响功能正确性）。
-- 代码侧:  V50 落地后 RatingServiceImpl 两处 catch(DuplicateKeyException) 由"死代码兜底"
--          转为真实兜底（幂等成功返回），Redis SETNX 守卫保留为第一道防线。

-- ===== 1) bbs_ratinglike 存量重复行收敛（保留 update_time 最新，其次 id 最大） =====
DELETE older
FROM `bbs_ratinglike` older
JOIN `bbs_ratinglike` newer
  ON newer.`rating_id` = older.`rating_id`
 AND newer.`user_id` = older.`user_id`
 AND (
      newer.`update_time` > older.`update_time`
      OR (newer.`update_time` = older.`update_time` AND newer.`id` > older.`id`)
 );

-- ===== 2) bbs_ratinglike 唯一索引（守卫式） =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_ratinglike' AND INDEX_NAME = 'uk_ratinglike_rating_user');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_ratinglike` ADD UNIQUE KEY `uk_ratinglike_rating_user` (`rating_id`, `user_id`)',
    'SELECT ''uk_ratinglike_rating_user already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 旧普通索引 idx_rating_user(rating_id,user_id) 被唯一索引最左前缀完全覆盖，守卫删除
SET @idx_legacy_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_ratinglike' AND INDEX_NAME = 'idx_rating_user');
SET @sql = IF(@idx_legacy_exists > 0,
    'ALTER TABLE `bbs_ratinglike` DROP INDEX `idx_rating_user`',
    'SELECT ''idx_rating_user not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== 3) bbs_user_rating 存量重复行收敛（保留 update_time 最新，其次 id 最大） =====
DELETE older
FROM `bbs_user_rating` older
JOIN `bbs_user_rating` newer
  ON newer.`object_id` = older.`object_id`
 AND newer.`user_id` = older.`user_id`
 AND (
      newer.`update_time` > older.`update_time`
      OR (newer.`update_time` = older.`update_time` AND newer.`id` > older.`id`)
 );

-- ===== 4) bbs_user_rating 唯一索引（守卫式） =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user_rating' AND INDEX_NAME = 'uk_user_rating_object_user');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_user_rating` ADD UNIQUE KEY `uk_user_rating_object_user` (`object_id`, `user_id`)',
    'SELECT ''uk_user_rating_object_user already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== 5) like_count 对账（A-4 历史双计修复，事实源 = bbs_ratinglike 中 is_dislike=0 的行数） =====
UPDATE `bbs_user_rating` ur
LEFT JOIN (
    SELECT `rating_id`, SUM(`is_dislike` = 0) AS like_cnt
    FROM `bbs_ratinglike`
    GROUP BY `rating_id`
) t ON t.`rating_id` = ur.`id`
SET ur.`like_count` = COALESCE(t.like_cnt, 0)
WHERE ur.`like_count` <> COALESCE(t.like_cnt, 0);
