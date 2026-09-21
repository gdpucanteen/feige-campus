-- =====================================================================================
-- V8 身份运行时事实：令牌撤销清单、登录失败锁、MFA 入册票据
-- （支撑 identity.port.TokenVerifier#isRevoked / LoginLockPolicy）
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

-- session_family_revocation 已移除（Agent E 孤儿表清零 2026-09-22）：Refresh Token 整族撤销
-- 的真实落点是 token_revocation 里 reason=FAMILY_REPLAY 的撤销行（上表），本表零读写方。
-- sms_verification_code 已移除（同上）：V2 无短信通道（管理员二次因子走 TOTP，
-- AdminMfaService），短信验证码表是预留位、零读写方。短信登录落地时由新迁移补回。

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
('principal_login_state',     'TENANT_OWNED', 'tenant_id', 'account_id', 0, NULL,                                       90,   NULL, 'identity', 'V8__identity_runtime_facts.sql'),
('mfa_enrollment_ticket',     'TENANT_OWNED', 'tenant_id', 'account_id', 0, 'secret_ref,secret_ciphertext,provisioning_uri_digest', 30, NULL, 'identity', 'V8__identity_runtime_facts.sql');
