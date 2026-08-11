-- U4: 回滚 V4__security_fixes_and_new_tables.sql
-- 回滚: 移除新增表和索引

DROP TABLE IF EXISTS `bbs_hot_post_user`;
DROP TABLE IF EXISTS `bbs_hot_post_library`;
DROP INDEX IF EXISTS `uk_bbsconfig_key` ON `bbs_bbsconfig`;
DROP TABLE IF EXISTS `bbs_examine_question`;
DROP TABLE IF EXISTS `bbs_exchange_record`;
DROP TABLE IF EXISTS `bbs_exchange_item`;
DROP TABLE IF EXISTS `bbs_subscription_log`;
DROP INDEX IF EXISTS `uk_lottery_participant` ON `bbs_lottery_participant`;
