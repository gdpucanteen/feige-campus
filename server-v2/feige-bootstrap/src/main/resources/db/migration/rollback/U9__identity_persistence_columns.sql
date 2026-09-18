-- Rollback for V9__identity_persistence_columns.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
-- 生产不得回滚本文件：credential.identifier_* 一删，账号就无法再按登录标识查回；
-- device_session.status / tenant_membership.status 一删，已撤销的会话与撤权事实同时失忆。
SET FOREIGN_KEY_CHECKS = 0;

DROP TABLE IF EXISTS `school_access_policy`;

ALTER TABLE school
    DROP KEY uk_school_aggregate,
    DROP COLUMN aggregate_id;

ALTER TABLE student_verification
    DROP COLUMN review_deadline_at,
    DROP COLUMN revoked_by,
    DROP COLUMN revoke_reason;

ALTER TABLE tenant_membership
    DROP COLUMN tenant_version,
    DROP COLUMN status,
    DROP COLUMN platform_wide,
    DROP COLUMN status_reason;

ALTER TABLE device_session
    DROP COLUMN device_id,
    DROP COLUMN device_label,
    DROP COLUMN tenant_version,
    DROP COLUMN generation,
    DROP COLUMN status,
    DROP COLUMN absolute_expires_at,
    DROP COLUMN last_used_at,
    DROP COLUMN revoked_by;

ALTER TABLE credential
    DROP COLUMN identifier_ciphertext,
    DROP COLUMN identifier_hmac,
    DROP COLUMN password_version,
    DROP COLUMN last_used_at,
    DROP COLUMN rotated_by,
    DROP COLUMN created_at,
    DROP COLUMN updated_at,
    DROP COLUMN version,
    DROP COLUMN id;

ALTER TABLE account
    DROP COLUMN mfa_secret_ref,
    DROP COLUMN mfa_bound_at,
    DROP COLUMN last_login_at,
    DROP COLUMN status_changed_by,
    DROP COLUMN status_reason,
    DROP COLUMN retention_until,
    DROP COLUMN version;

UPDATE schema_catalog SET pii_columns = 'phone_ciphertext,phone_hmac_index' WHERE table_name = 'account';
UPDATE schema_catalog SET pii_columns = 'digest' WHERE table_name = 'credential';
DELETE FROM schema_catalog WHERE table_name = 'school_access_policy';

SET FOREIGN_KEY_CHECKS = 1;
