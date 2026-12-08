ALTER TABLE secondhand_listing
    ADD COLUMN takedown_at DATETIME(6) NULL,
    ADD CONSTRAINT chk_sh_listing_takedown CHECK (takedown_at IS NULL OR state = 'REMOVED');
