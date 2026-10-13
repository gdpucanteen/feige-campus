-- V83: 组局（2026-10-14 组局 v1）——时间/地点/人数上限事实侧表 + 报名成员表
-- （组局 = 论坛新内容类型 ContentType.PARTY：正文/媒体/审核与 POST 同链路；
--   组局事实与报名成员落侧表，与 content_poll_option/content_poll_vote 同一子表生命周期）。
--
-- 表语义：
--   content_party        —— 随发布固化的组局事实（时间/地点/人数上限/报名截止）+ 条件 UPDATE 维护的
--                           有效报名数与乐观锁版本；signed_up_count 只由 join/quit 的条件更新推进。
--   content_party_member —— 一人一行（(content_id, account_id) 唯一）；退出 = 置 withdrawn_at
--                           （保留行供"退出后再报名"重新激活），有效报名 = withdrawn_at IS NULL。

CREATE TABLE content_party (
    content_id         BINARY(16)  NOT NULL COMMENT '内容主键（一条 PARTY 内容恰一行）',
    tenant_id          BIGINT      NOT NULL,
    party_at           DATETIME(6) NOT NULL COMMENT '组局时间（创建时必须晚于当前时刻）',
    location           VARCHAR(128) NOT NULL COMMENT '组局地点（1~128 字符）',
    capacity           INT         NOT NULL COMMENT '人数上限（2~500）',
    signup_deadline_at DATETIME(6) NULL COMMENT '报名截止；NULL = 组局时间即截止',
    signed_up_count    INT         NOT NULL DEFAULT 0 COMMENT '当前有效报名数（join/quit 条件 UPDATE 维护）',
    version            BIGINT      NOT NULL DEFAULT 1 COMMENT '乐观锁版本（每次报名/退出推进）',
    PRIMARY KEY (content_id),
    KEY idx_content_party_tenant_time (tenant_id, party_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：组局事实（内容子事实，随内容生命周期）';

CREATE TABLE content_party_member (
    content_id   BINARY(16)  NOT NULL,
    tenant_id    BIGINT      NOT NULL,
    account_id   BINARY(16)  NOT NULL COMMENT '报名人（USER_OWNED 事实的归属主体）',
    joined_at    DATETIME(6) NOT NULL COMMENT '最近一次报名（重新激活时刷新）',
    withdrawn_at DATETIME(6) NULL COMMENT '退出时间；NULL = 报名有效',
    PRIMARY KEY (content_id, account_id),
    KEY idx_content_party_member_tenant_account (tenant_id, account_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：组局报名事实（一人一行，退出置 withdrawn_at 保留行）';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('content_party', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'content', 'V83__content_party.sql'),
    ('content_party_member', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'content', 'V83__content_party.sql');
