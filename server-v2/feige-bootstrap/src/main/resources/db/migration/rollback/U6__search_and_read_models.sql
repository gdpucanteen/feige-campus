-- Rollback for V6__search_and_read_models.sql
-- 逆序删除本迁移新建的表；数据回滚不适用（账务与审计事实只能反向分录），
-- 因此本文件只在"整库重建/演练环境销毁重跑"场景执行，生产禁止直接跑。
SET FOREIGN_KEY_CHECKS = 0;
DROP TABLE IF EXISTS `cross_tenant_analytics_view`;
DROP TABLE IF EXISTS `admin_export_job`;
DROP TABLE IF EXISTS `stats_counter`;
DROP TABLE IF EXISTS `feed_rank_bucket`;
DROP TABLE IF EXISTS `search_hot_word`;
DROP TABLE IF EXISTS `search_index_build_run`;
DROP TABLE IF EXISTS `search_document_content`;
SET FOREIGN_KEY_CHECKS = 1;
