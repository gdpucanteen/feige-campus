CREATE TABLE reaction_display_adjustment (
    tenant_id BIGINT NOT NULL,
    target_type VARCHAR(16) CHARACTER SET ascii NOT NULL,
    target_id BINARY(16) NOT NULL,
    adjustment BIGINT NOT NULL DEFAULT 0,
    revision BIGINT NOT NULL DEFAULT 0,
    changed_by BINARY(16) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, target_type, target_id),
    KEY idx_reaction_adjustment_target (target_type, target_id, tenant_id)
) ENGINE=InnoDB COMMENT='TENANT_OWNED audited display-only adjustment; never a reaction fact';

CREATE TABLE comment_pin_state (
    tenant_id BIGINT NOT NULL,
    content_id BINARY(16) NOT NULL,
    source VARCHAR(16) CHARACTER SET ascii NOT NULL,
    comment_id BINARY(16) NOT NULL,
    actor_id BINARY(16) NOT NULL,
    revision BIGINT NOT NULL,
    pinned_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, content_id, source),
    UNIQUE KEY uk_comment_pin_target_source (tenant_id, comment_id, source),
    KEY idx_comment_pin_target (tenant_id, comment_id)
) ENGINE=InnoDB COMMENT='TENANT_OWNED current author/admin pin slots';

CREATE TABLE comment_pin_event (
    event_id BINARY(16) NOT NULL,
    tenant_id BIGINT NOT NULL,
    content_id BINARY(16) NOT NULL,
    comment_id BINARY(16) NOT NULL,
    source VARCHAR(16) CHARACTER SET ascii NOT NULL,
    action VARCHAR(32) CHARACTER SET ascii NOT NULL,
    actor_id BINARY(16) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    PRIMARY KEY (event_id),
    KEY idx_comment_pin_event_thread (tenant_id, content_id, occurred_at, event_id),
    KEY idx_comment_pin_event_comment (tenant_id, comment_id, occurred_at)
) ENGINE=InnoDB COMMENT='TENANT_OWNED append-only comment pin lifecycle';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('reaction_display_adjustment', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'social', 'V219__forum_engagement_controls.sql'),
    ('comment_pin_state', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'social', 'V219__forum_engagement_controls.sql'),
    ('comment_pin_event', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL, NULL, NULL, 'social', 'V219__forum_engagement_controls.sql');
