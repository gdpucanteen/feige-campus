ALTER TABLE secondhand_order_listing_snapshot
    ADD COLUMN image_release_after DATETIME(6) NULL,
    ADD COLUMN images_released_at DATETIME(6) NULL,
    ADD KEY idx_sh_order_image_release (image_release_after, images_released_at);

CREATE TABLE secondhand_order_image_retention_settings (
    tenant_id BIGINT NOT NULL,
    retention_days SMALLINT NOT NULL,
    revision BIGINT NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by BINARY(16) NOT NULL,
    PRIMARY KEY (tenant_id),
    CONSTRAINT ck_sh_order_image_retention_days CHECK (retention_days BETWEEN 0 AND 3650)
) ENGINE=InnoDB COMMENT='学校级二手订单图片保留策略；0 表示永久保留';

CREATE TABLE secondhand_order_image_hold (
    tenant_id BIGINT NOT NULL,
    order_id BINARY(16) NOT NULL,
    hold_type VARCHAR(16) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    placed_by BINARY(16) NOT NULL,
    placed_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, order_id, hold_type),
    CONSTRAINT fk_sh_order_image_hold_order FOREIGN KEY (tenant_id, order_id)
        REFERENCES secondhand_order (tenant_id, id),
    CONSTRAINT ck_sh_order_image_hold_type CHECK (hold_type IN ('LEGAL', 'DISPUTE'))
) ENGINE=InnoDB COMMENT='二手订单图片法律/争议保全的当前有效 hold';

CREATE TABLE secondhand_order_image_hold_audit (
    id BINARY(16) NOT NULL,
    tenant_id BIGINT NOT NULL,
    order_id BINARY(16) NOT NULL,
    hold_type VARCHAR(16) NULL,
    action VARCHAR(16) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    actor_id BINARY(16) NULL,
    operation_key VARCHAR(196) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sh_image_hold_operation (tenant_id, operation_key),
    KEY idx_sh_image_hold_audit_order (tenant_id, order_id, created_at),
    CONSTRAINT fk_sh_order_image_hold_audit_order FOREIGN KEY (tenant_id, order_id)
        REFERENCES secondhand_order (tenant_id, id),
    CONSTRAINT ck_sh_order_image_hold_audit_type CHECK (hold_type IS NULL OR hold_type IN ('LEGAL', 'DISPUTE')),
    CONSTRAINT ck_sh_order_image_hold_audit_action CHECK (action IN ('HOLD', 'RELEASE', 'AUTO_RELEASE')),
    CONSTRAINT ck_sh_order_image_hold_audit_shape CHECK
        ((action = 'AUTO_RELEASE' AND hold_type IS NULL AND actor_id IS NULL)
         OR (action IN ('HOLD', 'RELEASE') AND hold_type IS NOT NULL AND actor_id IS NOT NULL))
) ENGINE=InnoDB COMMENT='二手订单图片保全追加审计与幂等事实';

UPDATE schema_catalog SET append_only = 0
WHERE table_name = 'secondhand_order_listing_snapshot_image';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_order_image_retention_settings', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V271__secondhand_order_image_retention.sql'),
    ('secondhand_order_image_hold', 'TENANT_OWNED', 'tenant_id', NULL, 0, 'reason',
     NULL, NULL, 'commerce', 'V271__secondhand_order_image_retention.sql'),
    ('secondhand_order_image_hold_audit', 'TENANT_OWNED', 'tenant_id', NULL, 1, 'reason,operation_key,request_hash',
     NULL, NULL, 'commerce', 'V271__secondhand_order_image_retention.sql');
