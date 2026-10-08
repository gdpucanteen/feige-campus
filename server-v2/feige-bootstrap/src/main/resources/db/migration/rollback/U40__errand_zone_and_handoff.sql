-- U40__errand_zone_and_handoff.sql (rollback of V40)
-- 前置条件：执行前对 errand_campus_zone / errand_handoff 全量备份/导出；停写闸门内执行。
-- 丢的是服务区域配置与交接事实：区域行是运营配置（可按当期口径重建），
-- 交接行是骑手换人前的商定事实——已 CONFIRMED 的换人结果保存在 errand_order.rider_id 上
-- （本表不回写订单列，删表不造成任何订单行为不一致），丢掉的只是"谁提议交给谁、几点确认"的过程证据，
-- operation_audit 里 errand.handoff.* 的审计行仍可回溯。

DELETE FROM schema_catalog WHERE created_by_migration = 'V40__errand_zone_and_handoff.sql';
DROP TABLE IF EXISTS `errand_handoff`;
DROP TABLE IF EXISTS `errand_campus_zone`;
