ALTER TABLE secondhand_offer
    ADD CONSTRAINT chk_sh_offer_exclusive_undo CHECK (exclusive_reservation = FALSE) ENFORCED;
ALTER TABLE secondhand_offer
    DROP CHECK chk_sh_offer_exclusive_undo,
    DROP INDEX idx_sh_offer_exclusive_listing,
    DROP INDEX idx_sh_offer_exclusive_buyer,
    DROP INDEX idx_sh_offer_exclusive_cancel,
    DROP COLUMN exclusive_reservation;
