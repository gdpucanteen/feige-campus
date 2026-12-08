-- Keep the authenticated publisher/rider order pages bounded by the party rather than
-- scanning all tenant orders and sorting the matching rows by the UUIDv7 cursor.
ALTER TABLE errand_order
    ADD INDEX idx_errand_publisher_page (tenant_id, requester_id, id),
    ADD INDEX idx_errand_rider_page (tenant_id, rider_id, id);
