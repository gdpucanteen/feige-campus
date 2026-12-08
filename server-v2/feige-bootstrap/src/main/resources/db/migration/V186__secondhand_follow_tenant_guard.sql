-- V186 二手安全收口：卖家关注关系按租户幂等；商品留言按作者数据库行锁串行频控。
--
-- seller_follow 旧唯一键 (follower_id, seller_id) 会让账号跨校迁移后无法在新校重新关注，
-- 也会让 upsert 的冲突回读依赖调用方过滤。关系身份改为完整三元组。
ALTER TABLE `seller_follow`
    DROP INDEX `uk_seller_follow_pair`,
    ADD UNIQUE KEY `uk_seller_follow_tenant_pair` (`tenant_id`, `follower_id`, `seller_id`);

-- 每个 (tenant_id, author_id) 一行。首次发言幂等建行，随后 SELECT ... FOR UPDATE；
-- 频控重查、幂等 claim、留言 insert 与 complete 均在调用方同一事务内完成。
-- 作者级锁跨 UTC 日界，不按日拆行，避免日界两侧请求各自通过窗口检查。
CREATE TABLE `secondhand_listing_comment_author_lock` (
    `tenant_id` BIGINT      NOT NULL,
    `author_id` BINARY(16)  NOT NULL,
    PRIMARY KEY (`tenant_id`, `author_id`)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：二手留言作者频控行锁；不承载业务事实';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_listing_comment_author_lock', 'TENANT_OWNED', 'tenant_id', 'author_id', 0, NULL,
     NULL, NULL, 'commerce', 'V186__secondhand_follow_tenant_guard.sql');
