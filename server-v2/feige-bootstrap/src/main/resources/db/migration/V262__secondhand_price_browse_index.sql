-- Both price directions use the same ordered index. The visibility flags precede the cursor keys.
ALTER TABLE secondhand_listing
    ADD INDEX idx_sh_listing_browse_price (tenant_id, state, anonymous, deleted_at, price_minor, id),
    ALGORITHM=INPLACE, LOCK=NONE;
