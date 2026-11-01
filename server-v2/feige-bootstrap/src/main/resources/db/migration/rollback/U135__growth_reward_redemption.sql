-- =====================================================================================
-- V135 回滚：积分兑换商城（目录 + 兑换事实）
-- =====================================================================================

DELETE FROM schema_catalog WHERE created_by_migration = 'V135__growth_reward_redemption.sql';

DROP TABLE IF EXISTS `reward_redemption`;
DROP TABLE IF EXISTS `growth_reward`;
