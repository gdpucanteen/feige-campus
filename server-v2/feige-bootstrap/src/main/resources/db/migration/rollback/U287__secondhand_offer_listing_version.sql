-- Do not reopen expired offers with missing confirmation evidence.
ALTER TABLE secondhand_offer DROP CHECK ck_offer_listing_version, DROP COLUMN listing_version;
