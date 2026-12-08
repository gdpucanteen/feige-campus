ALTER TABLE secondhand_order
    DROP INDEX idx_sh_order_buyer_pending,
    DROP INDEX idx_sh_order_buyer_listing;
DROP TABLE IF EXISTS secondhand_buyer_reservation_lock;
DELETE FROM schema_catalog WHERE table_name = 'secondhand_buyer_reservation_lock';
