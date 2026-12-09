ALTER TABLE secondhand_meetup_policy
    ADD COLUMN private_rescheduling_allowed BOOLEAN NULL
        COMMENT 'NULL preserves the original private rescheduling behavior';
