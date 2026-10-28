-- =====================================================================================
-- V121 管理端导出产物格式落库（admin_export_job.format）
--
-- 背景：契约 ExportCreateRequest.format 早已声明 [CSV, XLSX]，但 worker 此前只产 CSV，
-- format 只拼在 filter_ciphertext 的事实串里。worker 要按格式分流写出器，不能靠反向
-- 解析自由文本——这里把产物格式升格为独立事实列。
--
-- 口径：
--   * 存量行一律 CSV（V6 起只产过 CSV），NOT NULL DEFAULT 'CSV'。
--   * CHECK 收型（CSV / XLSX），与 ExportFormat 枚举一一对应。
--   * 不进 schema_catalog：admin_export_job 已在 V6 登记，本迁移只加列。
-- =====================================================================================
ALTER TABLE admin_export_job
    ADD COLUMN format VARCHAR(8) NOT NULL DEFAULT 'CSV'
        COMMENT '产物格式（CSV / XLSX）；worker 按此选择写出器与对象 key 扩展名'
    AFTER scope;

ALTER TABLE admin_export_job
    ADD CONSTRAINT ck_admin_export_job_format CHECK (format IN ('CSV', 'XLSX'));
