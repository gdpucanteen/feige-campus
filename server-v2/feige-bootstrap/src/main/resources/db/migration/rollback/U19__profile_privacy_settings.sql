-- Rollback for V19__profile_privacy_settings.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行：先删表（设置事实随表消失），再摘目录登记。
-- 回滚后 GET/PUT /api/v2/profile-privacy 立即失去载体，两条路由必须退回 503——
-- 没有任何一列可以承载私信准入策略与五个可见性开关，"存在客户端本地"不是回退方案。

DROP TABLE IF EXISTS `profile_privacy_setting`;

DELETE FROM schema_catalog WHERE table_name = 'profile_privacy_setting'
   AND created_by_migration = 'V19__profile_privacy_settings.sql';
