-- U121：回滚 V121（admin_export_job.format 列）。
--
-- 回滚意味着 XLSX 产物格式能力下线：worker 回到只认 CSV。format 列随回滚删除，
-- 历史 XLSX 任务（若有）的对象 key 仍在，但不再有列区分格式。
ALTER TABLE admin_export_job DROP CHECK ck_admin_export_job_format;

ALTER TABLE admin_export_job DROP COLUMN format;
