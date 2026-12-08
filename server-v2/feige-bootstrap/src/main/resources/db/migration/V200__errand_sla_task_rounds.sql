ALTER TABLE errand_sla_task
    ADD COLUMN first_responded_at DATETIME(6) NULL,
    ADD COLUMN next_follow_up_at DATETIME(6) NULL,
    ADD COLUMN open_round TINYINT GENERATED ALWAYS AS (CASE WHEN status = 'OPEN' THEN 1 ELSE NULL END) STORED,
    DROP INDEX uk_sla_task_dedupe,
    ADD UNIQUE KEY uk_sla_task_dedupe (tenant_id, order_id, kind, open_round);
