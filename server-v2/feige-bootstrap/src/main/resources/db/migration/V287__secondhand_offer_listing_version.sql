ALTER TABLE secondhand_offer ADD COLUMN listing_version BIGINT NULL AFTER listing_id,
    ADD CONSTRAINT ck_offer_listing_version CHECK (listing_version IS NULL OR listing_version >= 1);

-- Legacy offers have no buyer-confirmed revision. Release live offers without rewriting their history.
UPDATE secondhand_offer SET state='EXPIRED', version=version+1, updated_at=UTC_TIMESTAMP(6)
WHERE listing_version IS NULL AND state IN ('PENDING','ACCEPTED');
