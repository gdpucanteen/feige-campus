-- This link is sensitive case history. Refuse rollback after the first association is written.
ALTER TABLE feedback_ticket_dm_report_link
    ADD CONSTRAINT chk_feedback_ticket_dm_report_link_empty CHECK (report_id IS NULL) ENFORCED;
DROP TABLE IF EXISTS `feedback_ticket_dm_report_link`;
DELETE FROM schema_catalog WHERE table_name = 'feedback_ticket_dm_report_link';
