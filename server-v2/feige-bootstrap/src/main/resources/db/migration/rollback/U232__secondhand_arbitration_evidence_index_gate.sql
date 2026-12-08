-- Do not remove the deletion guard while any encrypted arbitration document exists.
ALTER TABLE secondhand_order_arbitration
    ADD CONSTRAINT chk_sh_arbitration_index_rollback_empty CHECK (order_id IS NULL) ENFORCED;

ALTER TABLE secondhand_order_arbitration
    DROP INDEX idx_sh_arbitration_evidence_index_gate,
    DROP COLUMN evidence_media_index_complete;
