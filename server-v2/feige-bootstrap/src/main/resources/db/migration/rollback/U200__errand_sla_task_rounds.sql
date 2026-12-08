ALTER TABLE errand_sla_task
    DROP INDEX uk_sla_task_dedupe,
    ADD UNIQUE KEY uk_sla_task_dedupe (tenant_id, order_id, kind),
    ADD CONSTRAINT ck_sla_u200_no_followup CHECK (first_responded_at IS NULL AND next_follow_up_at IS NULL);

ALTER TABLE errand_sla_task
    DROP CHECK ck_sla_u200_no_followup,
    DROP COLUMN first_responded_at,
    DROP COLUMN next_follow_up_at,
    DROP COLUMN open_round;
