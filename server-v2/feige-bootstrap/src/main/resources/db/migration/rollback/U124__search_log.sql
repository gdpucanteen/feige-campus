-- U124：回滚 V124（搜索行为日志表）。
--
-- 回滚意味着聚合搜索行为日志整条能力下线：表连同 schema_catalog 登记一并删除。
-- 历史搜索词数据随表丢弃（这是行为遥测，不是资金/账务事实）。
DELETE FROM schema_catalog WHERE table_name = 'search_log';

DROP TABLE IF EXISTS `search_log`;
