-- Rollback is fail-closed once a message attribution has been written.
ALTER TABLE secondhand_order_message_link
    ADD CONSTRAINT chk_secondhand_order_message_link_empty CHECK (message_id IS NULL) ENFORCED;
DROP TABLE IF EXISTS `secondhand_order_message_link`;
DELETE FROM schema_catalog WHERE table_name = 'secondhand_order_message_link';
