-- Rollback for V4__etl_bookkeeping_withheld.sql
-- 本版本按 2026-09-22 决策扣留了原 ETL 簿记 4 表（见 V4 文件头），未建任何表，
-- 因此没有可回滚的对象。保留文件以满足"每条迁移一对一回滚"门禁
-- （check-v2-migrations R2 / check-schema-catalog ROLLBACK_MISSING）。
-- 下面两条是显式 no-op 语句：纯注释脚本会被 ScriptUtils 拒绝（'script' must not be
-- null or empty），回滚演练（V2MigrationRehearsalIT）要逐支真执行所有 U 文件。
SET FOREIGN_KEY_CHECKS = 0;
SET FOREIGN_KEY_CHECKS = 1;
