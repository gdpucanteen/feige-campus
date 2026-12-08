DROP TABLE IF EXISTS `secondhand_listing_publication_agreement`;
DROP TABLE IF EXISTS `secondhand_listing_publication`;
ALTER TABLE secondhand_listing DROP INDEX uk_sh_listing_agreement_owner;

DELETE FROM schema_catalog WHERE table_name IN ('secondhand_listing_publication_agreement', 'secondhand_listing_publication');
DELETE FROM agreement_action_policy_clause WHERE action_key = 'SECONDHAND_LISTING_PUBLISH';
DELETE FROM agreement_action_policy WHERE action_key = 'SECONDHAND_LISTING_PUBLISH';
