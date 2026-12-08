ALTER TABLE secondhand_listing
    ADD INDEX idx_sh_photo_review_school_seller (tenant_id, seller_id, id);
