ALTER TABLE secondhand_channel_complaint
    DROP CHECK ck_sh_complaint_escalation,
    DROP CHECK ck_sh_complaint_assignment,
    DROP INDEX idx_sh_complaint_due,
    DROP COLUMN escalated_by,
    DROP COLUMN escalated_at,
    DROP COLUMN response_due_at,
    DROP COLUMN assignee_id;

UPDATE schema_catalog
SET pii_columns = 'merchant_ref,complaint_ref,order_no,channel_source_ref,channel_verified_by,created_by,updated_by'
WHERE table_name = 'secondhand_channel_complaint';
