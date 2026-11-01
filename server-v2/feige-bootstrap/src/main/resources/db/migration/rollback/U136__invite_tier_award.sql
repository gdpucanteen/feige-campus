-- =====================================================================================
-- V136 回滚：邀请阶梯奖励达成事实
-- =====================================================================================

DELETE FROM schema_catalog WHERE created_by_migration = 'V136__invite_tier_award.sql';

DROP TABLE IF EXISTS `invite_tier_award`;
