CREATE TABLE school_user_sanction (
    id BINARY(16) NOT NULL,
    tenant_id BIGINT NOT NULL,
    subject_id BINARY(16) NOT NULL,
    starts_at DATETIME(6) NOT NULL,
    ends_at DATETIME(6) NULL,
    revoked_at DATETIME(6) NULL,
    revoked_by BINARY(16) NULL,
    version BIGINT NOT NULL,
    public_reason VARCHAR(512) NOT NULL,
    internal_evidence_ciphertext LONGBLOB NOT NULL,
    case_reference VARCHAR(128) NOT NULL,
    operator_id BINARY(16) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_school_user_sanction_active (tenant_id, subject_id, revoked_at, starts_at, ends_at),
    KEY idx_school_user_sanction_subject (tenant_id, subject_id, created_at, id),
    CONSTRAINT chk_school_user_sanction_window CHECK (ends_at IS NULL OR ends_at > starts_at),
    CONSTRAINT chk_school_user_sanction_version CHECK (version >= 1)
) ENGINE=InnoDB COMMENT='校级个人处分聚合，与账号mute/平台封禁分离';

CREATE TABLE school_user_sanction_action (
    tenant_id BIGINT NOT NULL,
    sanction_id BINARY(16) NOT NULL,
    action_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (sanction_id, action_key),
    KEY idx_school_user_sanction_action_lookup (tenant_id, action_key, sanction_id)
) ENGINE=InnoDB COMMENT='处分覆盖的已接通BusinessAction';

CREATE TABLE school_user_sanction_command (
    tenant_id BIGINT NOT NULL,
    actor_id BINARY(16) NOT NULL,
    operation VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_type VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_id VARCHAR(128) NOT NULL,
    source_role VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_digest CHAR(64) CHARACTER SET ascii NOT NULL,
    sanction_id BINARY(16) NOT NULL,
    resulting_version BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (tenant_id, actor_id, operation, request_key),
    KEY idx_school_user_sanction_command_subject (tenant_id, sanction_id, created_at)
) ENGINE=InnoDB COMMENT='校级个人处分命令幂等账';

CREATE TABLE school_user_sanction_decision (
    id BINARY(16) NOT NULL,
    tenant_id BIGINT NOT NULL,
    sanction_id BINARY(16) NOT NULL,
    actor_id BINARY(16) NOT NULL,
    operation VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_type VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_id VARCHAR(128) NOT NULL,
    source_role VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    version BIGINT NOT NULL,
    before_diff_ciphertext LONGBLOB NULL,
    after_diff_ciphertext LONGBLOB NOT NULL,
    public_reason VARCHAR(512) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_school_user_sanction_decision_subject (tenant_id, sanction_id, occurred_at, id)
) ENGINE=InnoDB COMMENT='处分创建和解除的追加式差异审计';

CREATE TABLE school_user_sanction_appeal (
    id BINARY(16) NOT NULL,
    tenant_id BIGINT NOT NULL,
    sanction_id BINARY(16) NOT NULL,
    subject_id BINARY(16) NOT NULL,
    appeal_ciphertext LONGBLOB NOT NULL,
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    submitted_at DATETIME(6) NOT NULL,
    reviewed_by BINARY(16) NULL,
    reviewed_at DATETIME(6) NULL,
    review_ciphertext LONGBLOB NULL,
    version BIGINT NOT NULL,
    PRIMARY KEY (id),
    KEY idx_school_user_sanction_appeal_subject (tenant_id, subject_id, submitted_at, id),
    KEY idx_school_user_sanction_appeal_case (tenant_id, sanction_id, status)
) ENGINE=InnoDB COMMENT='处分本人申诉与校方裁决';

CREATE TABLE school_user_sanction_notice_outbox (
    id BINARY(16) NOT NULL,
    tenant_id BIGINT NOT NULL,
    recipient_id BINARY(16) NOT NULL,
    sanction_id BINARY(16) NOT NULL,
    operation VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    payload_ciphertext LONGBLOB NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    last_error VARCHAR(40) NULL,
    retry_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    delivered_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    KEY idx_school_user_sanction_notice_due (delivered_at, retry_at, created_at, id)
) ENGINE=InnoDB COMMENT='事务提交后投递处分本人站内通知的持久 outbox';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('school_user_sanction', 'TENANT_OWNED', 'tenant_id', 'subject_id', 0, 'internal_evidence_ciphertext', NULL, NULL, 'identity', 'V203__school_user_sanctions.sql'),
    ('school_user_sanction_action', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL, NULL, NULL, 'identity', 'V203__school_user_sanctions.sql'),
    ('school_user_sanction_command', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL, NULL, NULL, 'identity', 'V203__school_user_sanctions.sql'),
    ('school_user_sanction_decision', 'TENANT_OWNED', 'tenant_id', NULL, 1, 'before_diff_ciphertext,after_diff_ciphertext', NULL, NULL, 'identity', 'V203__school_user_sanctions.sql'),
    ('school_user_sanction_appeal', 'TENANT_OWNED', 'tenant_id', 'subject_id', 0, 'appeal_ciphertext,review_ciphertext', NULL, NULL, 'identity', 'V203__school_user_sanctions.sql'),
    ('school_user_sanction_notice_outbox', 'TENANT_OWNED', 'tenant_id', 'recipient_id', 0, 'payload_ciphertext', NULL, NULL, 'identity', 'V203__school_user_sanctions.sql');
