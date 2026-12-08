CREATE TABLE feedback_ticket_dm_report_link (
    tenant_id BIGINT NOT NULL,
    feedback_ticket_id BINARY(16) NOT NULL,
    report_id BINARY(16) NOT NULL,
    linked_by BINARY(16) NOT NULL,
    linked_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, feedback_ticket_id),
    UNIQUE KEY uk_feedback_ticket_dm_report (tenant_id, report_id),
    KEY idx_feedback_ticket_dm_report_ticket (feedback_ticket_id)
) ENGINE=InnoDB COMMENT='TENANT_OWNED immutable support ticket link to one authorized direct-message report';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('feedback_ticket_dm_report_link', 'TENANT_OWNED', 'tenant_id', 'linked_by', 1, 'linked_by',
     NULL, NULL, 'social', 'V223__feedback_ticket_direct_message_report_link.sql');
