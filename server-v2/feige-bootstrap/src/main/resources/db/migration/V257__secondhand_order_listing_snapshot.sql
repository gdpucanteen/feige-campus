ALTER TABLE secondhand_order ADD UNIQUE KEY uk_sh_order_tenant_id (tenant_id, id);

CREATE TABLE secondhand_order_listing_snapshot (
    tenant_id              BIGINT      NOT NULL,
    order_id               BINARY(16)  NOT NULL,
    listing_version        BIGINT      NOT NULL,
    description_ciphertext LONGBLOB    NOT NULL,
    condition_level        VARCHAR(24) NOT NULL,
    category               VARCHAR(32) NULL,
    image_count            TINYINT     NOT NULL,
    PRIMARY KEY (tenant_id, order_id),
    CONSTRAINT fk_sh_listing_snapshot_order FOREIGN KEY (tenant_id, order_id)
        REFERENCES secondhand_order (tenant_id, id),
    CONSTRAINT ck_sh_listing_snapshot_images CHECK (image_count BETWEEN 0 AND 9)
) ENGINE = InnoDB COMMENT = '下单时的商品说明和成色';

CREATE TABLE secondhand_order_listing_snapshot_image (
    tenant_id BIGINT     NOT NULL,
    order_id  BINARY(16) NOT NULL,
    position  TINYINT    NOT NULL,
    media_id  BINARY(16) NOT NULL,
    PRIMARY KEY (tenant_id, order_id, position),
    KEY idx_sh_listing_snapshot_image_media (media_id),
    CONSTRAINT fk_sh_listing_snapshot_image_order FOREIGN KEY (tenant_id, order_id)
        REFERENCES secondhand_order_listing_snapshot (tenant_id, order_id),
    CONSTRAINT fk_sh_listing_snapshot_image_media FOREIGN KEY (media_id) REFERENCES media_object (id),
    CONSTRAINT ck_sh_listing_snapshot_image_position CHECK (position BETWEEN 0 AND 8)
) ENGINE = InnoDB COMMENT = '订单留证图片引用及原始顺序';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_order_listing_snapshot', 'TENANT_OWNED', 'tenant_id', NULL, 1, 'description_ciphertext',
     NULL, NULL, 'commerce', 'V257__secondhand_order_listing_snapshot.sql'),
    ('secondhand_order_listing_snapshot_image', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V257__secondhand_order_listing_snapshot.sql');
