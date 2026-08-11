-- U5: 回滚 V5__service_layer_race_condition_fixes.sql
-- 回滚: 移除关注唯一约束、报名人数字段

DROP INDEX IF EXISTS `uk_focus_uid_tid` ON `bbs_focus`;
ALTER TABLE `sign_up_activity` DROP COLUMN IF EXISTS `current_count`;
