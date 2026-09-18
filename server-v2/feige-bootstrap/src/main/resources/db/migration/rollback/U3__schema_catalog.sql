-- Rollback for V3__schema_catalog.sql
-- 逆序删除本迁移新建的表；数据回滚不适用（账务与审计事实只能反向分录），
-- 因此本文件只在"整库重建/演练环境销毁重跑"场景执行，生产禁止直接跑。
SET FOREIGN_KEY_CHECKS = 0;
DROP TABLE IF EXISTS `schema_catalog`;
SET FOREIGN_KEY_CHECKS = 1;
