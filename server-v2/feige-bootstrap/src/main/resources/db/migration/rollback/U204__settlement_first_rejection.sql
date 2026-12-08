ALTER TABLE commerce_settlement_command ADD CONSTRAINT ck_settlement_u204_no_rejection CHECK (first_rejected_at IS NULL);
ALTER TABLE commerce_settlement_command DROP CHECK ck_settlement_u204_no_rejection, DROP COLUMN first_rejected_at;
