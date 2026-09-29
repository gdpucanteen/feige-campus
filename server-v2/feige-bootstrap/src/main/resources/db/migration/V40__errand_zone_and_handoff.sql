-- V40__errand_zone_and_handoff.sql
-- 跑腿 6.1 校园服务区域 + 骑手中转交接。
--
-- 设计事实：
--   * errand_campus_zone 一行一个"（租户, 校园, 区域名）"的服务区域与开放时段：
--     campus_id 与 errand_order.campus_id 同一标识空间（BINARY(16)，接单闸直接按订单校园取行，
--     不经任何数值换算）；UNIQUE KEY uk_zone (tenant_id, campus_id, name) 是"同校同区不重名"的
--     落库裁决；
--     open_minute/close_minute 都是 0~1439 的当日分钟，close_minute < open_minute 表示跨零点
--     （如 22:00 开、次日 06:00 关）；close == open 视为零宽窗口（永不开放）；
--     接单/履约的服务范围判据是"该 campus 至少有一条 serviceable=1 的区域且时刻落在
--     任一开放时段内"——校园一条区域都没配置 = 不限制（向后兼容，未配置的校园不拦）；
--   * errand_handoff 一行一次中转交接：UNIQUE KEY uk_handoff_open (order_id, status, from_rider)
--     保证"同单同发起骑手同时只有一条 OPEN（OFFERED）"；OFFERED→CONFIRMED/CANCELLED 走
--     row_version CAS，双方确认后订单 rider 换人（errand_order 侧条件更新），原骑手失权由
--     "rider_id 不再是 from_rider"自然成立，本表不回写订单列；
--   * stage 是发起交接那一刻订单的主流程态（ACCEPTED/PICKED_UP），交接不可跨这两个阶段；
--   * 两表都登记 TENANT_OWNED（owner_team=commerce），所有查询谓词必须带 tenant_id。

CREATE TABLE errand_campus_zone (
    id          BINARY(16)  NOT NULL,
    tenant_id   BIGINT      NOT NULL,
    campus_id   BINARY(16)  NOT NULL COMMENT '订单所属校园（与 errand_order.campus_id 同一标识空间）',
    name        VARCHAR(64) NOT NULL COMMENT '区域名（如东区/宿舍区）',
    open_minute INT         NOT NULL COMMENT '当日开放起始分钟（0~1439）',
    close_minute INT        NOT NULL COMMENT '当日结束分钟（0~1439；close<open 表示跨零点）',
    serviceable TINYINT(1)  NOT NULL DEFAULT 1,
    created_by  BINARY(16)  NOT NULL,
    created_at  DATETIME(6) NOT NULL,
    updated_at  DATETIME(6) NOT NULL,
    row_version BIGINT      NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_zone (tenant_id, campus_id, name),
    KEY idx_zone_campus (tenant_id, campus_id, serviceable)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：校园服务区域与开放时段；订单接单/履约的服务范围判据';

CREATE TABLE errand_handoff (
    id                BINARY(16)  NOT NULL,
    tenant_id         BIGINT      NOT NULL,
    order_id          BINARY(16)  NOT NULL,
    from_rider        BINARY(16)  NOT NULL,
    to_rider          BINARY(16)  NOT NULL,
    stage             VARCHAR(16) NOT NULL COMMENT '交接时订单阶段 ACCEPTED/PICKED_UP',
    evidence_media_id BINARY(16)  NULL COMMENT '交接现场照片（媒体上下文引用）',
    from_confirmed_at DATETIME(6) NOT NULL COMMENT '发起即确认',
    to_confirmed_at   DATETIME(6) NULL COMMENT '承接骑手确认时刻',
    status            VARCHAR(16) NOT NULL DEFAULT 'OFFERED' COMMENT 'OFFERED/CONFIRMED/CANCELLED',
    created_by        BINARY(16)  NOT NULL,
    created_at        DATETIME(6) NOT NULL,
    updated_at        DATETIME(6) NOT NULL,
    row_version       BIGINT      NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_handoff_open (order_id, status, from_rider),
    KEY idx_handoff_tenant_status (tenant_id, status)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：骑手中转交接事实；双方确认后订单 rider 换人，原骑手失去操作权';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('errand_campus_zone', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     1095, NULL, 'commerce', 'V40__errand_zone_and_handoff.sql'),
    ('errand_handoff', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     1095, NULL, 'commerce', 'V40__errand_zone_and_handoff.sql');
