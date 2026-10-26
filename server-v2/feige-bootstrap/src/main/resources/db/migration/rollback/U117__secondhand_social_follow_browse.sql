-- U117: 回滚 V117 关注卖家 + 浏览足迹
--
-- 回滚意味着二手社交关注/足迹能力整体下线：两张表连同已写入的关注关系与足迹一并丢弃。
-- 代码与表同时回退，不存在"只回退一半"的合法状态；schema_catalog 登记同步删除。

DELETE FROM schema_catalog WHERE table_name IN
    ('seller_follow', 'browse_history');

DROP TABLE IF EXISTS `browse_history`;
DROP TABLE IF EXISTS `seller_follow`;
