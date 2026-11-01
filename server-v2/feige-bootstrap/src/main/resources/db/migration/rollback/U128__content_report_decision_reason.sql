-- U128 回滚：移除举报裁决理由列（V128）。
ALTER TABLE content_report
    DROP COLUMN decision_reason;
