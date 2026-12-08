ALTER TABLE secondhand_listing
    DROP INDEX idx_sh_listing_browse_price,
    ALGORITHM=INPLACE, LOCK=NONE;
