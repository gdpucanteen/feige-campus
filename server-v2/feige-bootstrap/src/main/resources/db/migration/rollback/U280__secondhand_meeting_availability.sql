ALTER TABLE secondhand_order_meetup
    DROP INDEX idx_sh_meeting_availability,
    DROP COLUMN availability_notice_sent,
    DROP COLUMN availability_checked_version;
