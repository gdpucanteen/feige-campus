-- Rollback for V4__historical_id_map.sql
-- 逆序删除本迁移新建的表；数据回滚不适用（账务与审计事实只能反向分录），
-- 因此本文件只在"整库重建/演练环境销毁重跑"场景执行，生产禁止直接跑。
SET FOREIGN_KEY_CHECKS = 0;
DROP TABLE IF EXISTS `import_variance`;
DROP TABLE IF EXISTS `import_table_checkpoint`;
DROP TABLE IF EXISTS `historical_id_map`;
DROP TABLE IF EXISTS `import_batch`;
SET FOREIGN_KEY_CHECKS = 1;
