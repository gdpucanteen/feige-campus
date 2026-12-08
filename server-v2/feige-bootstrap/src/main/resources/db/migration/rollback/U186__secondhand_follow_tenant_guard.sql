-- U186 回滚 V186 卖家关注租户唯一键与留言作者频控行锁。
--
-- 前置条件：回滚代码后不得再产生跨租户同 (follower_id, seller_id) 关系。
-- 若 V186 之后已出现这种合法关系，下面恢复旧唯一键的 ALTER 必须失败，不能静默删行；
-- 需先人工合并/迁移这些关系，再重跑回滚。先执行这条 fail-fast ALTER，避免锁表与目录先被拆除。

ALTER TABLE `seller_follow`
    DROP INDEX `uk_seller_follow_tenant_pair`,
    ADD UNIQUE KEY `uk_seller_follow_pair` (`follower_id`, `seller_id`);

DROP TABLE IF EXISTS `secondhand_listing_comment_author_lock`;

DELETE FROM `schema_catalog`
WHERE `table_name` = 'secondhand_listing_comment_author_lock';
