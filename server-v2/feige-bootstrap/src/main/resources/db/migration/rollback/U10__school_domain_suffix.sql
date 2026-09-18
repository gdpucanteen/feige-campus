-- Rollback for V10__school_domain_suffix.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行：删列等于让已认证学生的归属学校无法复算。
ALTER TABLE school DROP COLUMN domain_suffix_ciphertext;
UPDATE schema_catalog SET pii_columns = NULL WHERE table_name = 'school';
