ALTER TABLE commerce_settlement_command ADD COLUMN first_rejected_at DATETIME(6) NULL;
UPDATE commerce_settlement_command SET first_rejected_at=updated_at WHERE state='REJECTED' AND first_rejected_at IS NULL;
