-- Rollback for V45__secondhand_user_profile_access.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行：删表即丢弃"谁看过谁的档案"的审计痕。
-- 档案本体是聚合查询不落库，无列可回滚；写侧自 V45 起依赖本表，回滚后档案查看会撞
-- Unknown table——即本迁移之前的形态（没有二手 360° 档案入口）。

DELETE FROM schema_catalog WHERE created_by_migration = 'V45__secondhand_user_profile_access.sql';
DROP TABLE IF EXISTS `secondhand_user_profile_access`;
