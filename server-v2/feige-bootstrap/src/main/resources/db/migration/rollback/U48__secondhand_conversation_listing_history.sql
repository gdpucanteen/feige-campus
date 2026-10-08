DELETE FROM schema_catalog WHERE created_by_migration = 'V48__secondhand_conversation_listing_history.sql';
DROP TABLE IF EXISTS `conversation_listing_link`;