-- =====================================================================================
-- V129 管理端审批中心：operation_approval + operation_approval_decision
--
-- 背景（M2 残余：订单审批中心）：订单强操作此前只要求请求体带一个任意 UUID 作为
-- approvalId，`operation_audit.approval_ref` 也只是把那个 UUID 抄进审计行。结果是
--   * 谁都能拿一个随机 UUID 执行强制退款/放款/仲裁——"审批"只是一格必填文本；
--   * 没有审批单实体，就没有"谁申请、谁复核、何时到期、是否已被别的动作用掉"的可查事实；
--   * 金额分级与双人复核（四眼原则）无处落地。
--
-- 口径：
--   * 金额分级：amount_minor IS NULL 或 < 100000 分（¥1000）→ required_approvals=1；
--              >= 100000 分 → required_approvals=2。阈值常量在 ApprovalPolicy，改这里必须同步。
--   * 申请人不得复核自己的单（应用层按 requested_by 判定），复核人之间也必须互不相同
--     （uk_approval_actor 唯一键兜底，并发双击不会记成两票）。
--   * 状态机：PENDING → APPROVED / REJECTED；APPROVED → EXECUTED；
--            PENDING/APPROVED 超时 → EXPIRED（读路径惰性收敛）。
--   * 单次使用：执行动作时按 version CAS 把 APPROVED 改成 EXECUTED，与领域动作同一事务；
--     动作失败回滚，审批单不会被烧掉。
--   * 决策行 append-only：谁在何时投了什么票是事实，不允许改写；表上不建 updated_at。
--   * 两张表都是 TENANT_OWNED：校级管理员的审批单只在本校可见可复核。
-- =====================================================================================

CREATE TABLE operation_approval (
    id                  BINARY(16)   NOT NULL COMMENT '审批单 ID（UUIDv7，时间序）',
    tenant_id           BIGINT       NOT NULL COMMENT '归属学校；执行动作时审批单必须与 ActiveTenant 同租户',
    action              VARCHAR(64)  NOT NULL COMMENT '被审批的动作码（= SensitiveAction.name()，如 FORCE_REFUND）',
    target_type         VARCHAR(64)  NOT NULL COMMENT '目标表名（secondhand_order / errand_order）',
    target_id           BINARY(16)   NOT NULL COMMENT '目标聚合 ID',
    amount_minor        BIGINT       NULL     COMMENT '涉及金额（最小货币单位分）；无金额动作为 NULL，执行时必须严格相等',
    currency            VARCHAR(3)   NULL     COMMENT '币种；amount_minor 为 NULL 时也为 NULL',
    reason              VARCHAR(500) NOT NULL COMMENT '申请理由（申请人与复核人都可见）',
    required_approvals  TINYINT      NOT NULL COMMENT '所需复核票数：1=单人复核，2=双人复核（金额 >= ¥1000）',
    approved_count      TINYINT      NOT NULL DEFAULT 0 COMMENT '已通过的复核票数（驳回不计数，直接终结）',
    state               VARCHAR(16)  NOT NULL COMMENT 'PENDING / APPROVED / REJECTED / EXECUTED / EXPIRED',
    requested_by        BINARY(16)   NOT NULL COMMENT '申请人账号 ID；复核人不得等于它',
    requested_role      VARCHAR(32)  NOT NULL COMMENT '申请人角色',
    requested_at        DATETIME(6)  NOT NULL COMMENT '申请时刻（UTC）',
    expires_at          DATETIME(6)  NOT NULL COMMENT '过期时刻（UTC，默认申请后 24h）',
    executed_at         DATETIME(6)  NULL     COMMENT '实际执行动作时刻（UTC）；仅 EXECUTED 有值',
    executed_by         BINARY(16)   NULL     COMMENT '执行人账号 ID；仅 EXECUTED 有值',
    version             BIGINT       NOT NULL DEFAULT 0 COMMENT '乐观锁版本号（复核与执行都按它 CAS）',
    updated_at          DATETIME(6)  NOT NULL COMMENT '最后一次状态变更时刻（UTC）',
    PRIMARY KEY (id),
    KEY idx_approval_tenant_state (tenant_id, state, expires_at, id),
    KEY idx_approval_target (tenant_id, target_type, target_id, action, state)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：管理端审批单（申请→复核→执行，单次使用）';

CREATE TABLE operation_approval_decision (
    id            BINARY(16)   NOT NULL COMMENT '决策行 ID（UUIDv7）',
    approval_id   BINARY(16)   NOT NULL COMMENT '审批单 ID',
    tenant_id     BIGINT       NOT NULL COMMENT '归属学校（与审批单同租户）',
    actor_id      BINARY(16)   NOT NULL COMMENT '复核人账号 ID',
    actor_role    VARCHAR(32)  NOT NULL COMMENT '复核人角色',
    decision      VARCHAR(16)  NOT NULL COMMENT 'APPROVE / REJECT',
    comment       VARCHAR(500) NULL     COMMENT '复核意见（驳回必填）',
    decided_at    DATETIME(6)  NOT NULL COMMENT '表决时刻（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_approval_actor (approval_id, actor_id),
    KEY idx_decision_approval (approval_id, decided_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append-only：审批表决事实（同一审批单同一人只允许一票）';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only,
                            pii_columns, retention_days, tenant_nullable_reason, owner_team,
                            created_by_migration)
VALUES ('operation_approval', 'TENANT_OWNED', 'tenant_id', 'requested_by', 0, NULL, NULL,
        NULL, 'platform', 'V129__operation_approval.sql');

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only,
                            pii_columns, retention_days, tenant_nullable_reason, owner_team,
                            created_by_migration)
VALUES ('operation_approval_decision', 'TENANT_OWNED', 'tenant_id', 'actor_id', 1, NULL, NULL,
        NULL, 'platform', 'V129__operation_approval.sql');
