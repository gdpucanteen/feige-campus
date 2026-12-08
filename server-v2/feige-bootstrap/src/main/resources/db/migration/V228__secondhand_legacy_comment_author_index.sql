-- Accelerate the self-service page for historical anonymous listing comments.
-- Tenant, author, anonymous, and published state remain fixed SQL predicates;
-- the ID range/order supports bounded cursor paging before ciphertext is decrypted.
CREATE INDEX idx_sh_lc_legacy_author
    ON secondhand_listing_comment (tenant_id, author_id, anonymous, state, id);
