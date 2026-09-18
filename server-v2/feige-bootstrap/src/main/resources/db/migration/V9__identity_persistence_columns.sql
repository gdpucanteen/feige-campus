-- =====================================================================================
-- V9 身份聚合的持久化补齐（主执行文档 附录B Task 4）
--
-- 起因：identity 的领域聚合是逐个字段建模的，而 V1 的表是按"看起来够用的列"建的。
-- 真要写 jOOQ 仓储时两侧就对不上了：聚合里十几个字段在表里没有落点，
-- 也就是说 V2 到目前为止没有任何一条业务链路能被真实数据库验证。
-- 本迁移只做一件事——把缺失的落点补上，不改动既有事实列的语义。
--
-- 三条刻意的设计选择：
--  1) 登录标识（手机号/邮箱）不写明文列：与 phone/student_number 同套路，
--     identifier_ciphertext + identifier_hmac 唯一索引。明文只用于精确查找时才解密。
--  2) Account.credentialId 不加冗余列：credential 自己有 id 主键，
--     account_id 已是它的 PK 前缀，仓储 JOIN 取回即可，两处存同一个引用迟早漂移。
--  3) 登录失败计数/锁定仍留在 principal_login_state（按 account+tenant 归属），
--     不在 credential 上再存一份：两处真源必然漂移，且锁定本来就是"账号×学校"维度的事实。
-- =====================================================================================

-- ---------------------------------------------------------------- account
ALTER TABLE account
    ADD COLUMN mfa_secret_ref    VARBINARY(256) NULL COMMENT 'TOTP 密钥引用，明文密钥在 mfa_enrollment_ticket' AFTER mfa_enabled,
    ADD COLUMN mfa_bound_at      DATETIME(6)    NULL AFTER mfa_secret_ref,
    ADD COLUMN last_login_at     DATETIME(6)    NULL AFTER updated_at,
    ADD COLUMN status_changed_by BINARY(16)     NULL COMMENT 'DISABLED/DELETED 必须能回答谁做的' AFTER last_login_at,
    ADD COLUMN status_reason     VARCHAR(512)   NULL AFTER status_changed_by,
    ADD COLUMN retention_until   DATETIME(6)    NULL COMMENT '注销墓碑的保留截止；资金事实要能继续追溯' AFTER status_reason,
    ADD COLUMN version           BIGINT         NOT NULL DEFAULT 1 AFTER retention_until,
    ADD KEY idx_account_mfa_ref (mfa_secret_ref);

-- ---------------------------------------------------------------- credential
ALTER TABLE credential
    ADD COLUMN id                    BINARY(16)     NOT NULL COMMENT '聚合标识；Account 侧靠 JOIN 取回，不另存冗余列' AFTER account_id,
    ADD COLUMN identifier_ciphertext VARBINARY(1024) NOT NULL COMMENT '登录标识密文（AES-256-GCM，AAD 绑 account_id）' AFTER id,
    ADD COLUMN identifier_hmac       CHAR(64)       NOT NULL COMMENT 'HMAC 索引：同标识全局唯一' AFTER identifier_ciphertext,
    ADD COLUMN password_version      BIGINT         NOT NULL DEFAULT 1 AFTER digest,
    ADD COLUMN last_used_at          DATETIME(6)    NULL AFTER password_version,
    ADD COLUMN rotated_by            BINARY(16)     NULL COMMENT '代客旋转凭据的管理员；本人改密也记本人' AFTER last_used_at,
    ADD COLUMN created_at            DATETIME(6)    NULL AFTER rotated_by,
    ADD COLUMN updated_at            DATETIME(6)    NULL AFTER created_at,
    ADD COLUMN version               BIGINT         NOT NULL DEFAULT 1 AFTER updated_at,
    ADD UNIQUE KEY uk_credential_id (id),
    ADD UNIQUE KEY uk_credential_identifier (identifier_hmac),
    ADD KEY idx_credential_account (account_id);

-- ---------------------------------------------------------------- device_session
ALTER TABLE device_session
    ADD COLUMN device_id           VARCHAR(128)   NULL COMMENT '客户端生成的设备标识；与指纹一起决定会话可信度' AFTER account_id,
    ADD COLUMN device_label        VARCHAR(64)    NULL AFTER device_id,
    ADD COLUMN tenant_version      BIGINT         NOT NULL DEFAULT 1 AFTER device_label,
    ADD COLUMN generation          INT            NOT NULL DEFAULT 1 COMMENT '轮换代数：0 是族根' AFTER tenant_version,
    ADD COLUMN status              VARCHAR(24)    NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/REVOKED/EXPIRED；revoked_at 只记时刻，判定看本列' AFTER generation,
    ADD COLUMN absolute_expires_at DATETIME(6)    NULL COMMENT '绝对上限：轮换不得无限延长会话寿命' AFTER status,
    ADD COLUMN last_used_at        DATETIME(6)    NULL AFTER absolute_expires_at,
    ADD COLUMN revoked_by          BINARY(16)     NULL AFTER last_used_at,
    ADD KEY idx_session_device (account_id, device_id),
    ADD KEY idx_session_status (status, expires_at);

-- ---------------------------------------------------------------- tenant_membership
ALTER TABLE tenant_membership
    ADD COLUMN tenant_version BIGINT       NOT NULL DEFAULT 1 COMMENT '该账号-学校关系的版本；切校/撤权 +1' AFTER role,
    ADD COLUMN status         VARCHAR(24)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/REVOKED/SUSPENDED' AFTER tenant_version,
    ADD COLUMN platform_wide  TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '平台级视图：仅 PLATFORM_ADMIN，且不与具体学校混淆' AFTER status,
    ADD COLUMN status_reason  VARCHAR(512) NULL AFTER platform_wide,
    ADD KEY idx_membership_status (tenant_id, status);

-- ---------------------------------------------------------------- student_verification
ALTER TABLE student_verification
    ADD COLUMN review_deadline_at DATETIME(6)    NULL COMMENT '审核时限：到期未审自动降级，不能靠人工记着' AFTER applied_at,
    ADD COLUMN revoked_by         BINARY(16)     NULL AFTER revoked_at,
    ADD COLUMN revoke_reason      VARCHAR(512)   NULL AFTER revoked_by,
    ADD KEY idx_verification_deadline (review_deadline_at, status),
    ADD KEY idx_verification_review_queue (tenant_id, status, applied_at);

-- ---------------------------------------------------------------- school
ALTER TABLE school
    ADD COLUMN aggregate_id BINARY(16) NOT NULL COMMENT '事件流用的 PublicId；主键 id 是数字租户 ID，不进契约' AFTER id,
    ADD UNIQUE KEY uk_school_aggregate (aggregate_id);

-- ---------------------------------------------------------------- school_access_policy
-- SchoolAccessPolicy 在 V1 里没有落点：模式和版本被塞进 school 表，
-- 但"谁改的、为什么改"没有位置，而策略变更是内容可见性的直接依据，必须可追责。
-- 因此独立成表，school.access_policy_mode/policy_version 保留为读模型冗余（由同一事务写入）。
CREATE TABLE school_access_policy (
    school_id                     BIGINT      NOT NULL,
    mode                          VARCHAR(32) NOT NULL COMMENT 'OFF/VERIFIED_ONLY/VERIFIED_SAME_SCHOOL',
    student_verification_enabled  TINYINT(1)  NOT NULL DEFAULT 0,
    policy_version                BIGINT      NOT NULL DEFAULT 1 COMMENT '每次变更 +1；缓存 key 与 ES filter 必带',
    updated_at                    DATETIME(6) NOT NULL,
    updated_by                    BINARY(16)  NULL COMMENT '系统初始化时为 NULL，人工变更必填',
    change_reason                 VARCHAR(512) NULL,
    PRIMARY KEY (school_id),
    KEY idx_access_policy_version (policy_version)
) ENGINE = InnoDB COMMENT 'GLOBAL：学校是租户本身；策略变更影响全域可见性判定';

-- ---------------------------------------------------------------- schema catalog 同步
-- 规则：任何 *_ciphertext 列必须登记进 pii_columns；登记了但表里没有也算违规。
UPDATE schema_catalog SET pii_columns = 'phone_ciphertext,phone_hmac_index,mfa_secret_ref'
    WHERE table_name = 'account';
UPDATE schema_catalog SET pii_columns = 'digest,identifier_ciphertext,identifier_hmac'
    WHERE table_name = 'credential';
UPDATE schema_catalog SET pii_columns = 'student_number_digest,student_number_hmac'
    WHERE table_name = 'student_verification';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
                            retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES
('school_access_policy', 'GLOBAL', NULL, NULL, 0, NULL, NULL, '策略以学校为主体，学校即租户本身', 'identity',
     'V9__identity_persistence_columns.sql');
