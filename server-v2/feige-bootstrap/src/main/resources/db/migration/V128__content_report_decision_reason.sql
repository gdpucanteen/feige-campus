-- =====================================================================================
-- V128 举报裁决理由落库（content_report.decision_reason）
--
-- 背景（M2 残余：举报结果页）：举报裁决早已要求管理员填写理由，领域 Report.decisionReason
-- 也一直携带，但表上没有承载列、仓储 map 硬编码 null，理由只进 operation_audit。
-- 举报人只能收到一条"举报已处理"的系统通知，看不到成立/驳回的理由，也没有可查的结果页。
--
-- 口径：
--   * 只有人工裁决（UPHELD/REJECTED）才有值；PENDING/FOLDED 保持 NULL。
--   * 宽度 500 与契约裁决请求 reason.maxLength 对齐，超长由领域先挡。
--   * 自动折叠（FOLDED）不是人工裁决，不写理由列；其策略原因仍由状态本身表达。
--   * 不进 schema_catalog：content_report 已在 V1 登记，本迁移只加列。
-- =====================================================================================

ALTER TABLE content_report
    ADD COLUMN decision_reason VARCHAR(500) NULL
        COMMENT '人工裁决理由（举报人可见）；PENDING/FOLDED 为 NULL'
        AFTER handler_id;
