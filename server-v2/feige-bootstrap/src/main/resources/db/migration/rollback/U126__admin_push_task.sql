-- U126: 回滚 V126（运营推送任务表）。
-- 回滚意味着"消息推送"能力整体下线：任务事实随表删除（站内信正文是运营自填文案，
-- 已发出的 notification 事实行不动——那是用户收件箱事实，不属于本任务表）。
DELETE FROM schema_catalog WHERE table_name = 'admin_push_task';

DROP TABLE IF EXISTS `admin_push_task`;
