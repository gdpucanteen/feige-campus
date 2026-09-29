-- V39__errand_sla_and_appeal.sql
-- 跑腿 6.2 分层 SLA 救援任务 + 6.4 风险误判申诉。
--
-- 设计事实：
--   * errand_sla_task 一行一个"（租户, 订单, 任务类型）"的救援任务；同一订单同一类型的
--     重复告警不重复建任务——UNIQUE KEY uk_sla_task_dedupe (tenant_id, order_id, kind) 是
--     幂等的最终裁决（服务层 INSERT 或 find-existing，重复告警原样返回既有行）；
--   * layer 是层内升级轴（WARN→BREACH→CRITICAL），只能升不能降；推进走 row_version CAS；
--   * status OPEN→DONE/CANCELLED 也是 CAS：已 DONE 的任务再关=CONFLICT，救援动作不重放；
--   * errand_risk_appeal 一单一申诉：UNIQUE KEY (tenant_id, order_id)，翻案（OVERTURNED）
--     之后不得对该单重复申诉；UPHELD=维持高风险、OVERTURNED=误判翻案，裁决并发单胜（CAS）；
--   * 两表都登记 TENANT_OWNED（owner_team=commerce），所有查询谓词必须带 tenant_id。

CREATE TABLE errand_sla_task (
    id          BINARY(16)   NOT NULL,
    tenant_id   BIGINT       NOT NULL,
    order_id    BINARY(16)   NOT NULL,
    kind        VARCHAR(32)  NOT NULL COMMENT '任务类型：ACCEPT_OVERDUE/AUTO_COMPLETE_BLOCK/LOCATION_STALE/RECEIPT_LOCKED/DISPUTE_IDLE/CUSTOM',
    layer       VARCHAR(16)  NOT NULL COMMENT '层内升级轴：WARN/BREACH/CRITICAL（只能升不能降）',
    owner       BINARY(16)   NULL COMMENT '指派处理人；NULL=未指派',
    due_at      DATETIME(6)  NULL COMMENT '处置截止；救援队列按它升序（NULL 最后）',
    status      VARCHAR(16)  NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/DONE/CANCELLED',
    result      VARCHAR(500) NULL COMMENT '关闭/取消时的处置结论',
    created_by  BINARY(16)   NOT NULL,
    created_at  DATETIME(6)  NOT NULL,
    updated_at  DATETIME(6)  NOT NULL,
    row_version BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sla_task_dedupe (tenant_id, order_id, kind),
    KEY idx_sla_task_queue (tenant_id, status, layer, due_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：跑腿分层 SLA 救援任务；同单同类型唯一，重复告警不重复建任务';

CREATE TABLE errand_risk_appeal (
    id          BINARY(16)   NOT NULL,
    tenant_id   BIGINT       NOT NULL,
    order_id    BINARY(16)   NOT NULL,
    appealed_by BINARY(16)   NOT NULL,
    reason      VARCHAR(500) NOT NULL COMMENT '申诉理由（2~500）',
    status      VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/UPHELD（维持高风险）/OVERTURNED（误判翻案）',
    resolution  VARCHAR(500) NULL COMMENT '裁决结论（2~500）',
    resolved_by BINARY(16)   NULL,
    resolved_at DATETIME(6)  NULL,
    created_at  DATETIME(6)  NOT NULL,
    updated_at  DATETIME(6)  NOT NULL,
    row_version BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_risk_appeal_order (tenant_id, order_id),
    KEY idx_risk_appeal_status (tenant_id, status)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：跑腿风险误判申诉；一单一申诉，翻案后不得重复申诉';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('errand_sla_task', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     365, NULL, 'commerce', 'V39__errand_sla_and_appeal.sql'),
    ('errand_risk_appeal', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     1095, NULL, 'commerce', 'V39__errand_sla_and_appeal.sql');
