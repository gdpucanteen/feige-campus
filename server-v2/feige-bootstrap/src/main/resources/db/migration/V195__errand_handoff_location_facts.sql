-- Each confirmed handoff snapshots the outgoing and incoming rider's location-consent segment boundary.
-- No history is synthesized for old confirmed handoffs because their consent and track boundaries cannot be recovered.
-- Exact coordinates follow the existing seven-day location retention and are erased by the location sweep.
CREATE TABLE errand_handoff_location_fact (
    tenant_id BIGINT NOT NULL,
    handoff_id BINARY(16) NOT NULL,
    order_id BINARY(16) NOT NULL,
    stage VARCHAR(16) NOT NULL,
    from_rider BINARY(16) NOT NULL,
    to_rider BINARY(16) NOT NULL,
    handoff_at DATETIME(6) NOT NULL,
    from_consent_version INT NULL,
    from_consent_text_version VARCHAR(32) NULL,
    from_consented_at DATETIME(6) NULL,
    from_first_lat DECIMAL(10,7) NULL,
    from_first_lng DECIMAL(10,7) NULL,
    from_first_accuracy_m INT NULL,
    from_first_captured_at DATETIME(6) NULL,
    from_last_lat DECIMAL(10,7) NULL,
    from_last_lng DECIMAL(10,7) NULL,
    from_last_accuracy_m INT NULL,
    from_last_captured_at DATETIME(6) NULL,
    to_consent_version INT NOT NULL,
    to_consent_text_version VARCHAR(32) NOT NULL,
    to_consented_at DATETIME(6) NOT NULL,
    to_first_lat DECIMAL(10,7) NULL,
    to_first_lng DECIMAL(10,7) NULL,
    to_first_accuracy_m INT NULL,
    to_first_captured_at DATETIME(6) NULL,
    coordinates_expires_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, handoff_id),
    KEY idx_handoff_location_retention (coordinates_expires_at, tenant_id, handoff_id),
    KEY idx_handoff_location_order (tenant_id, order_id, handoff_at)
) ENGINE=InnoDB COMMENT='交接定位授权与轨迹时段边界；精确坐标七天后匿名化';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES ('errand_handoff_location_fact', 'TENANT_OWNED', 'tenant_id', NULL, 0,
        'from_first_lat,from_first_lng,from_first_accuracy_m,from_first_captured_at,from_last_lat,from_last_lng,from_last_accuracy_m,from_last_captured_at,to_first_lat,to_first_lng,to_first_accuracy_m,to_first_captured_at',
        7, NULL, 'commerce', 'V195__errand_handoff_location_facts.sql');
