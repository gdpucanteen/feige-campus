ALTER TABLE secondhand_order_meetup
    ADD COLUMN availability_checked_version BIGINT NULL,
    ADD COLUMN availability_notice_sent BOOLEAN NOT NULL DEFAULT FALSE,
    ADD INDEX idx_sh_meeting_availability (meeting_at, tenant_id, order_id);
