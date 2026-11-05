-- Rollback for V144__user_consent.sql
-- 只在「整库重建 / 演练环境销毁重跑」场景执行：user_consent 是 append-only 同意事实，
-- 回滚即销毁举证链（表未上线无生产数据；上线后回滚须先按 V2-RECOVERY-DRILL 评估留存义务）。
DELETE FROM schema_catalog WHERE created_by_migration = 'V144__user_consent.sql';
DROP TABLE IF EXISTS `user_consent`;
