-- Removing this access restriction would re-expose moderated listings and allow relisting.
ALTER TABLE secondhand_listing
    ADD CONSTRAINT chk_sh_listing_takedown_undo_empty CHECK (takedown_at IS NULL) ENFORCED;
ALTER TABLE secondhand_listing
    DROP CHECK chk_sh_listing_takedown_undo_empty,
    DROP CHECK chk_sh_listing_takedown,
    DROP COLUMN takedown_at;
