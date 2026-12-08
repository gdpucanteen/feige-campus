-- Per-school settings for the legacy anonymous content notice and deadline policy.
CREATE TABLE secondhand_legacy_notice_policy (
    tenant_id                 BIGINT      NOT NULL COMMENT '学校租户',
    enabled                   TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '是否发送历史匿名内容提醒',
    reminder_interval_hours   SMALLINT    NOT NULL DEFAULT 168 COMMENT '提醒间隔（小时，1~720）',
    max_reminder_count         SMALLINT    NOT NULL DEFAULT 3 COMMENT '首次提醒计入总次数（1~10）',
    response_window_days       SMALLINT    NOT NULL DEFAULT 30 COMMENT '首次提醒后的作者处理期限（天，1~365）',
    overdue_action             VARCHAR(24) NOT NULL DEFAULT 'KEEP_PRIVATE'
        COMMENT '逾期动作 KEEP_PRIVATE/SOFT_DELETE',
    revision                   INT         NOT NULL DEFAULT 1 COMMENT '乐观锁版本',
    updated_at                 DATETIME(6) NOT NULL COMMENT '最后更新时间（UTC）',
    updated_by                 BINARY(16)  NOT NULL COMMENT '最后操作人账号',
    PRIMARY KEY (tenant_id),
    CONSTRAINT chk_secondhand_legacy_notice_values CHECK (
        enabled IN (0, 1)
        AND reminder_interval_hours BETWEEN 1 AND 720
        AND max_reminder_count BETWEEN 1 AND 10
        AND response_window_days BETWEEN 1 AND 365
        AND overdue_action IN ('KEEP_PRIVATE', 'SOFT_DELETE')
    )
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '历史匿名内容逐校通知与逾期处置策略';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_legacy_notice_policy', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V229__secondhand_legacy_notice_policy.sql');
