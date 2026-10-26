-- U118: 回滚 V118 类目/成色字典
--
-- 回滚意味着二手发布类目/成色字典能力整体下线：两张表连同种子数据一并丢弃。
-- 代码与表同时回退；schema_catalog 登记同步删除。

DELETE FROM schema_catalog WHERE table_name IN
    ('listing_category', 'listing_condition');

DROP TABLE IF EXISTS `listing_condition`;
DROP TABLE IF EXISTS `listing_category`;
