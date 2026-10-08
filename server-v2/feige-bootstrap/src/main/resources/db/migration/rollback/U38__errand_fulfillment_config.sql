-- U38__errand_fulfillment_config.sql (rollback of V38)
-- 前置条件：执行前对 errand_fulfillment_config 全量备份/导出；停写闸门内执行。
-- 丢的是配置版本链（草稿/历史版本）；已生效订单的策略快照在 errand_order 行上（V37 列），
-- 回滚本表不影响任何订单的既定行为——这是把"配置中心可回滚"设计成"快照在订单上"的原因。
-- 注意：order 政策快照与配置中心的耦合只在 placeOrder 读取时发生（快照随单冻结），
-- 因此删除版本链不会造成数据不一致，只失去"当前发布版本"的来源——服务层会退回内置缺省。

DELETE FROM schema_catalog WHERE created_by_migration = 'V38__errand_fulfillment_config.sql';
DROP TABLE IF EXISTS `errand_fulfillment_config`;
