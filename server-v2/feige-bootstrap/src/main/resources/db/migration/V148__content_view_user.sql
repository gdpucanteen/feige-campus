-- V148（浏览用户维度 UV/新用户，2026-11-06）：内容独立浏览用户事实表。
-- 一人一行：(content_id, account_id) 唯一；首次浏览 INSERT 成功 = 新浏览用户，
-- 重复浏览被唯一键挡住 = 老用户。总浏览量（PV）仍由 content_fact VIEW 维护（口径不变），
-- 本表只承载"几个人看过"（UV）与"当日新增观看用户"（first_view_at 当日窗口）两个新维度。
CREATE TABLE content_view_user (
    content_id    BINARY(16)  NOT NULL COMMENT '内容主键',
    tenant_id     BIGINT      NOT NULL,
    account_id    BINARY(16)  NOT NULL COMMENT '浏览者（匿名读者不记，与 VIEW 事实同口径）',
    first_view_at DATETIME(6) NOT NULL COMMENT '首次浏览时刻（当日新增观看用户的窗口判据）',
    PRIMARY KEY (content_id, account_id),
    KEY idx_content_view_user_tenant_first (tenant_id, first_view_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：内容独立浏览用户（一人一行，首次浏览固化时刻）';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('content_view_user', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'content', 'V148__content_view_user.sql');
