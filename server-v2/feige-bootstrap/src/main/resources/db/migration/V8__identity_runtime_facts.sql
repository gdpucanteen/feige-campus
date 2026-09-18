-- =====================================================================================
-- V8 身份运行时事实：令牌撤销清单、登录失败锁、短信验证码
-- （支撑 identity.port.TokenVerifier#isRevoked / LoginLockPolicy / SmsCodePort）
--
-- 撤销清单必须落库而不是只放 Redis：重启或缓存驱逐后，已登出/已封禁主体的 access 令牌
-- 不能因为清单丢失而复活。条目按 not_after 过期，可安全批量清理。
-- =====================================================================================

CREATE TABLE token_revocation (
    token_id            VARCHAR(64)  NOT NULL COMMENT 'access 令牌的 jti',
    tenant_id           BIGINT   NULL COMMENT '签发时的安全租户，仅用于审计归属',
    account_id          BINARY(16)   NULL,
    reason              VARCHAR(32)  NOT NULL COMMENT 'LOGOUT/DEVICE_REVOKED/ACCOUNT_DISABLED/PASSWORD_ROTATED/TENANT_SWITCH/FAMILY_REPLAY',
    revoked_at          DATETIME(6)  NOT NULL,
    not_after           DATETIME(6)  NOT NULL COMMENT '等于令牌自身过期时刻，到期条目可回收',
    PRIMARY KEY (token_id),
    KEY idx_revocation_expiry (not_after)
) ENGINE = InnoDB COMMENT 'GLOBAL：撤销查询只按 jti，不允许被租户收窄（否则跨设备登出失效）';

CREATE TABLE session_family_revocation (
    family_id           BINARY(16)   NOT NULL,
    tenant_id           BIGINT   NOT NULL,
    account_id          BINARY(16)   NOT NULL,
    reason              VARCHAR(48)  NOT NULL COMMENT 'REFRESH_REPLAY/ADMIN_KILL_ALL/ACCOUNT_DELETED',
    revoked_at          DATETIME(6)  NOT NULL,
    PRIMARY KEY (family_id),
    KEY idx_family_account (account_id, revoked_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：Refresh Token 重放后整族撤销的事实依据';

CREATE TABLE principal_login_state (
    account_id          BINARY(16)   NOT NULL,
    tenant_id           BIGINT   NOT NULL,
    failed_attempts     INT          NOT NULL DEFAULT 0,
    first_failure_at    DATETIME(6)  NULL,
    last_failure_at     DATETIME(6)  NULL,
    locked_until        DATETIME(6)  NULL,
    version             BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (account_id),
    KEY idx_login_lock (tenant_id, locked_until)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：锁定判定依据服务端事实，不按 IP 计数（代理/IP 可轮换）';

CREATE TABLE sms_verification_code (
    id                  BINARY(16)   NOT NULL,
    tenant_id           BIGINT   NOT NULL,
    phone_hmac_index    CHAR(64)     NOT NULL COMMENT '只存 HMAC 索引，明文手机号不入库',
    code_digest         VARBINARY(256) NOT NULL COMMENT '验证码摘要，防拖库后直接可用',
    purpose             VARCHAR(24)  NOT NULL COMMENT 'LOGIN/REGISTER/RESET_PASSWORD/BIND_DEVICE',
    state               VARCHAR(16)  NOT NULL COMMENT 'SENT/VERIFIED/EXPIRED/CONSUMED/INVALIDATED',
    attempts            INT          NOT NULL DEFAULT 0,
    max_attempts        INT          NOT NULL DEFAULT 5,
    sent_at             DATETIME(6)  NOT NULL,
    expires_at          DATETIME(6)  NOT NULL,
    verified_at         DATETIME(6)  NULL,
    PRIMARY KEY (id),
    KEY idx_sms_lookup (tenant_id, phone_hmac_index, purpose, state),
    KEY idx_sms_expiry (expires_at, state)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：一次性消费（CONSUMED），同一码不得二次验证';

CREATE TABLE mfa_enrollment_ticket (
    secret_ref          VARBINARY(256) NOT NULL COMMENT '密钥引用；明文共享密钥只存在于 secret_ciphertext',
    account_id          BINARY(16)   NOT NULL,
    tenant_id           BIGINT   NOT NULL,
    secret_ciphertext   LONGBLOB     NOT NULL COMMENT 'AES-256-GCM 加密的 TOTP 共享密钥，AAD 绑定 secret_ref',
    provisioning_uri_digest CHAR(64) NOT NULL COMMENT 'URI 含共享密钥，等价口令，只存摘要',
    state               VARCHAR(16)  NOT NULL COMMENT 'PENDING/CONFIRMED/EXPIRED/INVALIDATED',
    created_at          DATETIME(6)  NOT NULL,
    expires_at          DATETIME(6)  NOT NULL COMMENT '仅约束 PENDING 票据；CONFIRMED 后密钥长期有效，直到被 INVALIDATED',
    confirmed_at        DATETIME(6)  NULL,
    last_used_code_hash CHAR(64)     NULL COMMENT '重放保护：同一时间步的码只能用一次',
    invalidated_reason  VARCHAR(128) NULL,
    PRIMARY KEY (secret_ref),
    KEY idx_mfa_account (account_id, state)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES
('token_revocation',          'GLOBAL',       NULL,        NULL,         0, NULL,                                       60,   '撤销查询只按 jti，不能被租户收窄', 'identity', 'V8__identity_runtime_facts.sql'),
('session_family_revocation', 'TENANT_OWNED', 'tenant_id', NULL,         1, NULL,                                       400,  NULL, 'identity', 'V8__identity_runtime_facts.sql'),
('principal_login_state',     'TENANT_OWNED', 'tenant_id', 'account_id', 0, NULL,                                       90,   NULL, 'identity', 'V8__identity_runtime_facts.sql'),
('sms_verification_code',     'TENANT_OWNED', 'tenant_id', NULL,         0, 'phone_hmac_index,code_digest',             30,   NULL, 'identity', 'V8__identity_runtime_facts.sql'),
('mfa_enrollment_ticket',     'TENANT_OWNED', 'tenant_id', 'account_id', 0, 'secret_ref,secret_ciphertext,provisioning_uri_digest', 30, NULL, 'identity', 'V8__identity_runtime_facts.sql');
