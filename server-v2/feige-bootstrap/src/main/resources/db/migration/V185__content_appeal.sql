-- V185（W2-I-P1-002 收口，2026-11-15）：内容/评论治理申诉——content_appeal 表。
--
-- 背景：被治理（举报折叠/管理隐藏/删除）内容与被举报折叠评论的作者此前没有任何申诉入口；
-- 误处置的恢复依赖管理员人工记忆（审查 W2-I-P1-002）。本迁移补上申诉事实：
-- 作者对被治理目标提交申诉（一条 OPEN 申诉唯一），管理端裁决（成立→反转治理动作，维持→终态留档）。
--
-- 状态机：OPEN → UPHELD（成立，反转治理）/ REJECTED（维持原判）。终态不可翻转（服务层守卫）。
-- OPEN 唯一：同租户同目标一条 OPEN 申诉（生成列唯一键，V152 同型——软删行取 NULL 不判重的
-- 语义在这里不需要，本表无软删；IF(state='OPEN',1,NULL) 让终态行不占唯一键）。
-- SLA：due_at = 提交时刻 + 7 天（PM 拍板的裁决 SLA 口径），管理端队列按 due_at 推进，超期由
-- 管理端呈现层标记（不加定时任务、不加指标——运营面通过队列排序可见）。
-- 审计：裁决动作写 operation_audit（CONTENT_APPEAL_DECIDE，A6 同批新增）。
-- 理由明文：与 content_report.detail 同级（作者申诉陈述非 PII，管理端裁决可见）。

CREATE TABLE content_appeal (
    id               BINARY(16)   NOT NULL,
    tenant_id        BIGINT       NOT NULL,
    target_type      VARCHAR(16)  NOT NULL COMMENT 'CONTENT/COMMENT',
    target_id        BINARY(16)   NOT NULL,
    appellant_id     BINARY(16)   NOT NULL,
    original_state   VARCHAR(32)  NOT NULL COMMENT '提交时目标状态快照（HIDDEN/DELETED/COLLAPSED…）',
    reason           VARCHAR(1024) NOT NULL,
    state            VARCHAR(16)  NOT NULL COMMENT 'OPEN/UPHELD/REJECTED',
    decided_by       BINARY(16)   NULL,
    decided_at       DATETIME(6)  NULL,
    decision_reason  VARCHAR(500) NULL,
    due_at           DATETIME(6)  NOT NULL COMMENT '裁决 SLA：created_at + 7 天',
    created_at       DATETIME(6)  NOT NULL,
    updated_at       DATETIME(6)  NOT NULL,
    version          BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_appeal_open (tenant_id, target_type, target_id, (IF(state = 'OPEN', 1, NULL))),
    KEY idx_appeal_appellant (tenant_id, appellant_id, id),
    KEY idx_appeal_open_queue (tenant_id, state, due_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

-- schema_catalog 登记：与 content_report 同分类（作者申诉是举报链路的对侧事实）。
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('content_appeal', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL, NULL, 'social',
     'V185__content_appeal.sql');
