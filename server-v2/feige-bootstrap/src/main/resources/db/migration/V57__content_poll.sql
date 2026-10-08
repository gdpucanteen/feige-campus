-- V57: 投票机制（2026-10-06，重建 2026-10-05 摘除的 POLL 位）——选项随内容发布固化，投票一人一票可改
-- （此前删除原因：枚举位在但"无选项/计票事实表"；本批补齐两张事实表后 POLL 类型在契约回归，FE 下半批接入）。
--
-- 表语义：
--   content_poll_option —— 内容创建时固化的候选项（2~4 项，发布后不可变；随内容的编辑删除重建，
--                          与 content_topic/content_media 同一子表生命周期）。
--   content_poll_vote   —— 一人一票（(tenant_id, content_id, voter_id) 唯一）；改票 = 更新 option_id，
--                          计数按 option_id 聚合。投票是可逆低危事实，删表只损失计票分布。

CREATE TABLE content_poll_option (
    id          BINARY(16)  NOT NULL,
    tenant_id   BIGINT      NOT NULL,
    content_id  BINARY(16)  NOT NULL,
    option_index TINYINT    NOT NULL COMMENT '展示顺序，0 起',
    label       VARCHAR(64) NOT NULL,
    created_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_poll_option_content_idx (tenant_id, content_id, option_index),
    KEY idx_poll_option_content (tenant_id, content_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：投票帖候选项（内容子事实，随内容生命周期）';

CREATE TABLE content_poll_vote (
    id          BINARY(16)  NOT NULL,
    tenant_id   BIGINT      NOT NULL,
    content_id  BINARY(16)  NOT NULL,
    option_id   BINARY(16)  NOT NULL,
    voter_id    BINARY(16)  NOT NULL COMMENT '投票人（USER_OWNED 事实的归属主体）',
    created_at  DATETIME(6) NOT NULL,
    updated_at  DATETIME(6) NOT NULL COMMENT '改票时间；首票与 created_at 相同',
    PRIMARY KEY (id),
    UNIQUE KEY uk_poll_vote_voter (tenant_id, content_id, voter_id),
    KEY idx_poll_vote_option (tenant_id, option_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：投票事实（一人一票，改票 = 更新 option_id）';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('content_poll_option', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'content', 'V57__content_poll.sql'),
    ('content_poll_vote', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'content', 'V57__content_poll.sql');
