-- =====================================================================================
-- V88 安全策略可视化配置：把上一轮硬编码在代码里的安全参数落库成可配置项。
--
-- security_policy：key/value 配置表，承载登录失败锁定阈值、密码强度规则、异常登录告警开关。
--   应用侧带默认值兜底（库行缺失或解析失败时回落 IdentityPolicy.standard()），改库即生效
--   （访问方带 5s 短缓存），不需要重启。
-- admin_ip_whitelist：管理后台 /api/v2/admin/** 的 IP 白名单（单 IP 或 CIDR 网段），
--   从 application.yml（feige.v2.admin.ip-whitelist）迁到数据库，CRUD 经
--   /api/v2/admin/security/ip-whitelist。
--
-- 两表都是平台级安全配置（GLOBAL）：不分学校、不按租户收窄。白名单为空 = 不限制（默认行为，
-- 与旧配置留空语义一致）。
-- =====================================================================================

CREATE TABLE security_policy (
    policy_key      VARCHAR(64)   NOT NULL COMMENT '配置键（login_max_failed_attempts 等）',
    policy_value    VARCHAR(512)  NOT NULL COMMENT '配置值（字符串存储，按键解析为 int/bool）',
    description     VARCHAR(256)  NULL COMMENT '该配置项的说明（管理端展示用）',
    updated_at      DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6)
                                    COMMENT '最近修改时刻（UTC）',
    PRIMARY KEY (policy_key)
) ENGINE = InnoDB COMMENT '可配置安全策略：登录锁定阈值/密码强度/异常告警开关';

-- 9 条默认配置：与旧硬编码值一致（登录 5 次/15 分钟，密码最短 8 位）。
INSERT INTO security_policy (policy_key, policy_value, description) VALUES
    ('login_max_failed_attempts',      '5',    '连续登录失败多少次后锁定账号（不得小于 3）'),
    ('login_lock_duration_minutes',    '15',   '登录锁定时长（分钟）'),
    ('password_min_length',            '8',    '密码最小长度'),
    ('password_require_uppercase',     'true', '密码是否必须含大写字母'),
    ('password_require_lowercase',     'true', '密码是否必须含小写字母'),
    ('password_require_digit',         'true', '密码是否必须含数字'),
    ('password_require_special_char',  'false','密码是否必须含特殊字符'),
    ('alert_on_new_device',             'true', '新设备登录是否标记为异常并告警'),
    ('alert_on_new_ip',                 'true', '新 /24 IP 登录是否标记为异常并告警');

CREATE TABLE admin_ip_whitelist (
    id          BINARY(16)   NOT NULL COMMENT 'UUIDv7（16 字节）',
    cidr        VARCHAR(64)  NOT NULL COMMENT '单 IP 或 CIDR 网段（IPv4，如 203.0.113.10 或 10.20.0.0/16）',
    note        VARCHAR(256) NULL COMMENT '备注（来源/用途）',
    created_at  DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '录入时刻（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_admin_ip_whitelist_cidr (cidr)
) ENGINE = InnoDB COMMENT '管理后台 IP 白名单：空表 = 不限制';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only,
                            pii_columns, retention_days, tenant_nullable_reason, owner_team,
                            created_by_migration)
VALUES ('security_policy', 'GLOBAL', NULL, NULL, 0, NULL, NULL,
        '平台级安全配置，不分学校；所有学校共用同一套登录/密码策略', 'identity',
        'V88__security_policy_and_ip_whitelist.sql');

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only,
                            pii_columns, retention_days, tenant_nullable_reason, owner_team,
                            created_by_migration)
VALUES ('admin_ip_whitelist', 'GLOBAL', NULL, NULL, 0, NULL, NULL,
        '平台级管理后台访问控制，不分学校', 'identity',
        'V88__security_policy_and_ip_whitelist.sql');
