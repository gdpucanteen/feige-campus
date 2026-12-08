ALTER TABLE secondhand_channel_complaint
    ADD COLUMN assignee_id BINARY(16) NULL,
    ADD COLUMN response_due_at DATETIME(6) NULL,
    ADD COLUMN escalated_at DATETIME(6) NULL,
    ADD COLUMN escalated_by BINARY(16) NULL,
    ADD INDEX idx_sh_complaint_due (tenant_id, response_due_at, id),
    ADD CONSTRAINT ck_sh_complaint_assignment CHECK ((assignee_id IS NULL) = (response_due_at IS NULL)),
    ADD CONSTRAINT ck_sh_complaint_escalation CHECK (
        (escalated_at IS NULL AND escalated_by IS NULL)
        OR (escalated_at IS NOT NULL AND escalated_by IS NOT NULL AND assignee_id IS NOT NULL)
    );

UPDATE schema_catalog
SET pii_columns = 'merchant_ref,complaint_ref,order_no,channel_source_ref,channel_verified_by,created_by,updated_by,assignee_id,escalated_by'
WHERE table_name = 'secondhand_channel_complaint';
