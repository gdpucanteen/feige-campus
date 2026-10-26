-- U120：回滚 V120（客户端错误上报表）。
--
-- 回滚意味着错误上报整条能力下线：表连同 schema_catalog 登记一并删除。
-- 历史上报数据随表丢弃（这是可观测遥测，不是资金/账务事实）。
DELETE FROM schema_catalog WHERE table_name = 'client_error_report';

DROP TABLE IF EXISTS `client_error_report`;
