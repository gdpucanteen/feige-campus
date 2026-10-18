-- =====================================================================================
-- V86 登录安全审计表：每次登录成功/失败都落一行结构化事实。
--
-- 与 operation_audit 的分工：operation_audit 记"管理员做了哪个敏感动作"，只有动作码 + /24 IP + reason
-- 自由文本；本表记"一次登录尝试本身"，结构化承载客户端 IP 前缀、设备指纹、User-Agent、成功/失败原因
-- 与异常登录标记（新设备/新 IP），供 GET /api/v2/admin/security/login-logs 分页查询。
--
-- append_only：审计事实只增不改不删（保留期由回收任务按 retention_days 处理）。
-- tenant_id：归属学校；登录名不存在的撞库尝试 tenant_id=0（不归属任何学校，平台管理员跨校视图可见）。
-- 隐私纪律与 AdminAuditService.ipPrefix 同源：IP 只存 /24 前缀，不存完整地址。
-- =====================================================================================

CREATE TABLE login_audit (
    id                  BINARY(16)    NOT NULL COMMENT '行 ID（UUIDv7，时间序，做主键即翻页游标）',
    account_id          BINARY(16)    NULL COMMENT '账号 ID；登录名不存在的撞库尝试为 NULL',
    tenant_id           BIGINT        NOT NULL DEFAULT 0 COMMENT '归属学校；未知账号尝试为 0',
    identifier          VARCHAR(64)   NOT NULL COMMENT '尝试的登录名（归一化后）',
    success             TINYINT(1)    NOT NULL COMMENT '1=登录成功 / 0=失败',
    failure_reason      VARCHAR(128)  NULL COMMENT '失败原因（密码错误/账号锁定/登录名不存在）',
    ip_prefix           VARCHAR(64)   NULL COMMENT '客户端 IPv4 /24 前缀（PII 脱敏）',
    device_id           VARCHAR(128)  NULL COMMENT '设备 ID',
    device_fingerprint  VARCHAR(128)  NULL COMMENT '设备指纹（异常判定键之一）',
    user_agent          VARCHAR(256)  NULL COMMENT 'User-Agent',
    anomaly             TINYINT(1)    NOT NULL DEFAULT 0 COMMENT '1=异常登录（新设备或新 IP）',
    anomaly_reason      VARCHAR(128)  NULL COMMENT '异常原因',
    trace_id            VARCHAR(64)   NULL COMMENT '请求追踪 ID',
    occurred_at         DATETIME(6)   NOT NULL COMMENT '发生时刻（UTC）',
    PRIMARY KEY (id),
    KEY idx_login_audit_tenant_time (tenant_id, occurred_at),
    KEY idx_login_audit_account (account_id, occurred_at),
    KEY idx_login_audit_anomaly (anomaly, occurred_at)
) ENGINE = InnoDB COMMENT '登录安全审计：每次登录尝试的结构化事实（append-only）';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only,
                            pii_columns, retention_days, tenant_nullable_reason, owner_team,
                            created_by_migration)
VALUES ('login_audit', 'TENANT_OWNED', 'tenant_id', NULL, 1, 'identifier,ip_prefix', 180,
        '撞库尝试（登录名不存在）不归属任何学校，tenant_id 记 0', 'identity',
        'V86__login_audit.sql');
