-- Rollback for V41__secondhand_quota_membership_credit.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行：删表即丢弃配置版本链、会员权益、信用分事实与销毁审计。
-- 列回滚对齐 V26/U26 口径：anonymous 回 0（匿名商品回读为实名口径）、
-- conversation.listing_id 回 NULL、direct_message.destroyed_at 回 NULL；
-- 写侧自 V41 起依赖这些列/表，回滚后写路径会撞 Unknown column——即本迁移之前的形态。

-- 目录登记与表同生同灭：V41 给这 5 张表登记过数据分类行，只 DROP TABLE 会把幽灵表名留在
-- schema_catalog 里（对照 U66/U67/U49 的配对口径）。
DELETE FROM schema_catalog WHERE created_by_migration = 'V41__secondhand_quota_membership_credit.sql';

DROP TABLE IF EXISTS `secondhand_im_destroy_audit`;
DROP TABLE IF EXISTS `secondhand_credit_event`;
DROP TABLE IF EXISTS `secondhand_credit_score`;
DROP TABLE IF EXISTS `secondhand_membership_entitlement`;
DROP TABLE IF EXISTS `secondhand_global_setting`;

ALTER TABLE direct_message
    DROP KEY idx_message_destroy_scan,
    DROP COLUMN destroyed_at;

ALTER TABLE conversation
    DROP KEY idx_conversation_listing,
    DROP COLUMN listing_id;

ALTER TABLE secondhand_listing
    DROP COLUMN anonymous;
