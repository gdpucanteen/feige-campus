-- =====================================================
-- U32: 回滚 V32__r02_r03_r06_r07_ddl_followups.sql
-- 仅回滚本次迁移新增的列/索引/表，不删除兜底创建的既有业务表
-- =====================================================

-- ① bbs_announcement.imageUrl
ALTER TABLE `bbs_announcement` DROP COLUMN IF EXISTS `imageUrl`;

-- ② 索引（唯一/退化普通索引都尝试移除，幂等）
ALTER TABLE `bbs_reward` DROP INDEX IF EXISTS `uk_reward_content`;
ALTER TABLE `bbs_reward` DROP INDEX IF EXISTS `idx_reward_content`;
ALTER TABLE `bbs_signupinfo` DROP INDEX IF EXISTS `uk_signupinfo_activity_user`;
ALTER TABLE `bbs_signupinfo` DROP INDEX IF EXISTS `idx_signupinfo_activity_user`;
ALTER TABLE `bbs_hot_post_user` DROP INDEX IF EXISTS `uk_hot_post_user_content`;
ALTER TABLE `bbs_hot_post_user` DROP INDEX IF EXISTS `idx_hot_post_user_content`;

-- ④ bbs_userplate（V32 新表；若为存量遗留表则说明 V32 未创建它，DROP IF EXISTS 幂等）
DROP TABLE IF EXISTS `bbs_userplate`;
