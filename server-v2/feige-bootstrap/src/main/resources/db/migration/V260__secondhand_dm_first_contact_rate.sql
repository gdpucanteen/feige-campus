CREATE TABLE secondhand_dm_first_contact_rate (
    tenant_id BIGINT NOT NULL,
    buyer_id BINARY(16) NOT NULL,
    bucket_day DATE NOT NULL,
    used_count TINYINT UNSIGNED NOT NULL,
    PRIMARY KEY (tenant_id, buyer_id),
    CONSTRAINT ck_secondhand_dm_first_contact_count CHECK (used_count BETWEEN 0 AND 100)
) ENGINE = InnoDB COMMENT '陌生商品咨询首次成功发送的校级自然日计数';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES ('secondhand_dm_first_contact_rate', 'TENANT_OWNED', 'tenant_id', 'buyer_id', 0, NULL,
        NULL, NULL, 'social', 'V260__secondhand_dm_first_contact_rate.sql');
