-- school_access_policy.policy_version is the only current pointer for both write paths.
ALTER TABLE school_access_policy ADD COLUMN action_matrix JSON NULL;

CREATE TABLE school_policy_revision (
    tenant_id BIGINT NOT NULL,
    policy_version BIGINT NOT NULL,
    mode VARCHAR(40) NOT NULL,
    intake_enabled BOOLEAN NOT NULL,
    action_matrix JSON NOT NULL,
    source VARCHAR(32) NOT NULL,
    actor_id BINARY(16) NULL,
    reason VARCHAR(512) NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, policy_version)
) ENGINE=InnoDB;

CREATE TABLE school_policy_draft (
    tenant_id BIGINT NOT NULL,
    draft_version BIGINT NOT NULL,
    base_version BIGINT NOT NULL,
    proposal JSON NOT NULL,
    status VARCHAR(16) NOT NULL,
    scheduled_at DATETIME(6) NULL,
    attempts INT NOT NULL DEFAULT 0,
    failure_code VARCHAR(40) NULL,
    retry_at DATETIME(6) NULL,
    actor_id BINARY(16) NOT NULL,
    reason VARCHAR(512) NOT NULL,
    PRIMARY KEY (tenant_id),
    KEY idx_policy_due (status, scheduled_at, tenant_id)
) ENGINE=InnoDB;

CREATE TABLE school_policy_command (
    tenant_id BIGINT NOT NULL,
    actor_id BINARY(16) NOT NULL,
    request_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_digest CHAR(64) CHARACTER SET ascii NOT NULL,
    operation VARCHAR(16) NOT NULL,
    scheduled_at DATETIME(6) NULL,
    rollback_version BIGINT NULL,
    policy_version BIGINT NOT NULL,
    draft_version BIGINT NOT NULL,
    reason VARCHAR(512) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, actor_id, operation, request_key),
    KEY idx_policy_command_version (tenant_id, draft_version)
) ENGINE=InnoDB;

INSERT INTO school_policy_revision
    (tenant_id, policy_version, mode, intake_enabled, action_matrix, source, actor_id, reason, created_at)
SELECT school_id, policy_version, mode, student_verification_enabled, JSON_OBJECT(), 'EXISTING_SCHOOL',
       updated_by, change_reason, updated_at FROM school_access_policy;

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('school_policy_revision', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL, NULL, NULL, 'identity', 'V196__school_policy_workflow.sql'),
    ('school_policy_draft', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'identity', 'V196__school_policy_workflow.sql'),
    ('school_policy_command', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL, NULL, NULL, 'identity', 'V196__school_policy_workflow.sql');
