-- U6: 回滚 V6__course_rating_and_popup_indexes.sql
-- 回滚: 移除 ratinglike.is_dislike 字段、popupnoremind 索引

DROP INDEX IF EXISTS `idx_popupnoremind_user_type_school` ON `bbs_popupnoremind`;
ALTER TABLE `bbs_ratinglike` DROP COLUMN IF EXISTS `is_dislike`;
