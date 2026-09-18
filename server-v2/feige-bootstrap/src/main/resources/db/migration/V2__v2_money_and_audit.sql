-- =====================================================================================
-- V2 账务与审计基线（承接 V1__v2_baseline.sql）
--
-- 之所以从 V1 拆出：单文件超过 500 行后 DBA 无法逐行审。两份合起来才是文档 §7.2 所说的
-- "完整 V2 基础表 + 账务与审计结构"；拆分为纯可读性决定，不改变安装顺序。
--
-- 硬约束：
--   * money_ledger_entry 为 append-only —— 没有 updated_at / deleted_at，任何 UPDATE/DELETE
--     都必须被 DBA 权限模型拒绝；纠错只能通过 reversal_of 反向分录。
--   * 余额是派生值：ledger_account.balance_minor 必须与分录链一致，写路径同一事务内 CAS。
--   * business_event_id 唯一键是所有幂等路径的兜底，Redis 不参与最终判定。
-- =====================================================================================

CREATE TABLE ledger_account (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NULL COMMENT '平台级账户（担保池/收入户）为空，登记为 GLOBAL',
    kind              VARCHAR(32)  NOT NULL COMMENT 'USER_WALLET/PLATFORM_ESCROW/PLATFORM_REVENUE/RIDER_EARNING/REFUND_SUSPENSE/AI_TOKEN/SCORE/VIP_LIABILITY',
    owner_id          BINARY(16)   NULL,
    currency          CHAR(3)      NOT NULL DEFAULT 'CNY',
    balance_minor     BIGINT       NOT NULL DEFAULT 0 COMMENT '分录派生的物化余额，与分录同事务更新',
    frozen_minor      BIGINT       NOT NULL DEFAULT 0,
    version           BIGINT       NOT NULL DEFAULT 1,
    frozen            TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '账户级冻结（风控/争议）',
    opened_at         DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ledger_account (kind, owner_id, currency),
    KEY idx_ledger_account_tenant (tenant_id, kind)
) ENGINE = InnoDB COMMENT '账户主数据：余额是派生值，事实只在 money_ledger_entry';

CREATE TABLE money_ledger_entry (
    id                BINARY(16)   NOT NULL,
    business_event_id VARCHAR(160) NOT NULL COMMENT '幂等键：重复投递不得产生第二条分录',
    account_id        BINARY(16)   NOT NULL,
    direction         VARCHAR(8)   NOT NULL COMMENT 'DEBIT/CREDIT',
    amount_minor      BIGINT       NOT NULL COMMENT '恒为正，方向由 direction 表达',
    currency          CHAR(3)      NOT NULL,
    balance_after     BIGINT       NOT NULL COMMENT '必须等于上一条 balance_after 与本条 delta',
    source_type       VARCHAR(32)  NOT NULL COMMENT 'PAYMENT/REFUND/SETTLEMENT/WITHDRAWAL/TOP_UP/TIP/AI/SCORE/VIP/REVERSAL',
    source_id         BINARY(16)   NOT NULL,
    reversal_of       BINARY(16)   NULL COMMENT '反向分录指向被冲销分录；账本永不删改',
    tenant_id         BIGINT   NULL,
    operator_id       BINARY(16)   NULL,
    trace_id          VARCHAR(64)  NULL,
    occurred_at       DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ledger_business_event (business_event_id, account_id, direction),
    KEY idx_ledger_account_time (account_id, occurred_at),
    KEY idx_ledger_source (source_type, source_id)
) ENGINE = InnoDB COMMENT 'append-only 资金事实';

CREATE TABLE wallet_account (
    account_id        BINARY(16)   NOT NULL COMMENT '与 ledger_account(kind=USER_WALLET) 一对一',
    tenant_id         BIGINT   NOT NULL,
    wallet_ledger_id  BINARY(16)   NOT NULL,
    available_minor   BIGINT       NOT NULL DEFAULT 0,
    frozen_minor      BIGINT       NOT NULL DEFAULT 0,
    version           BIGINT       NOT NULL DEFAULT 1,
    updated_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (account_id),
    KEY idx_wallet_tenant (tenant_id)
) ENGINE = InnoDB COMMENT 'CAS(version) 更新；Redis 只做限流与加速，不作余额事实';

CREATE TABLE payment_order (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    payer_id          BINARY(16)   NOT NULL,
    business_type     VARCHAR(32)  NOT NULL COMMENT 'TOP_UP/VIP/AI_TOKEN/SECONDHAND/ERRAND/ACTIVITY/TIP/SCORE_REDEEM',
    business_id       BINARY(16)   NOT NULL,
    amount_minor      BIGINT       NOT NULL,
    currency          CHAR(3)      NOT NULL DEFAULT 'CNY',
    state             VARCHAR(24)  NOT NULL COMMENT 'CREATED/AUTHORIZED/PAID/FAILED/CLOSED/REFUNDED_PARTIAL/REFUNDED_FULL',
    channel           VARCHAR(24)  NOT NULL COMMENT 'WECHAT/TIANQUE/VIRTUAL/OFFLINE',
    channel_txn_id    VARCHAR(128) NULL,
    merchant_id       VARCHAR(64)  NULL,
    out_trade_no      VARCHAR(64)  NOT NULL COMMENT '商户订单号，回调按此定位原订单',
    idempotency_key   VARCHAR(128) NOT NULL,
    paid_at           DATETIME(6)  NULL,
    expires_at        DATETIME(6)  NULL,
    closed_at         DATETIME(6)  NULL,
    failure_reason    VARCHAR(256) NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    created_at        DATETIME(6)  NOT NULL,
    updated_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_payment_idempotency (idempotency_key),
    UNIQUE KEY uk_payment_out_trade_no (out_trade_no),
    KEY idx_payment_business (business_type, business_id),
    KEY idx_payment_state (tenant_id, state, expires_at)
) ENGINE = InnoDB COMMENT '支付意图与渠道状态；履约由 Outbox worker 驱动，不在提交回调里';

CREATE TABLE refund_order (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    payment_order_id  BINARY(16)   NOT NULL,
    amount_minor      BIGINT       NOT NULL,
    currency          CHAR(3)      NOT NULL DEFAULT 'CNY',
    state             VARCHAR(24)  NOT NULL COMMENT 'REQUESTED/PROCESSING/SUCCEEDED/FAILED',
    reason            VARCHAR(512) NOT NULL,
    business_event_id VARCHAR(160) NOT NULL,
    requested_by      BINARY(16)   NOT NULL,
    approval_ref      VARCHAR(128) NULL COMMENT '管理员强制退款必须留审批引用',
    channel_refund_id VARCHAR(128) NULL,
    succeeded_at      DATETIME(6)  NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    created_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_refund_business_event (business_event_id),
    KEY idx_refund_payment (payment_order_id, state)
) ENGINE = InnoDB COMMENT '累计退款不得超过实付，终态不可再迁';

CREATE TABLE settlement_record (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NULL,
    business_event_id VARCHAR(160) NOT NULL,
    kind              VARCHAR(32)  NOT NULL COMMENT '见 SettlementCommand.SettlementKind',
    aggregate_type    VARCHAR(32)  NOT NULL,
    aggregate_id      BINARY(16)   NOT NULL,
    payer_account_id  BINARY(16)   NULL,
    payee_account_id  BINARY(16)   NULL,
    amount_minor      BIGINT       NOT NULL,
    currency          CHAR(3)      NOT NULL,
    state             VARCHAR(24)  NOT NULL COMMENT 'REQUESTED/APPLIED/FAILED/COMPENSATED',
    trace_id          VARCHAR(64)  NULL,
    requested_at      DATETIME(6)  NOT NULL,
    applied_at        DATETIME(6)  NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_settlement_event (business_event_id),
    KEY idx_settlement_aggregate (aggregate_type, aggregate_id, kind)
) ENGINE = InnoDB COMMENT '业务结算状态，与账本分录分离但对账';

CREATE TABLE compensation_case (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NULL,
    kind              VARCHAR(32)  NOT NULL COMMENT 'LEDGER_IMBALANCE/RECONCILIATION_DIFFERENCE/CHANNEL_LOST/CALLBACK_UNRESOLVED/SETTLEMENT_STUCK',
    aggregate_type    VARCHAR(32)  NOT NULL,
    aggregate_id      BINARY(16)   NOT NULL,
    amount_minor      BIGINT       NULL,
    currency          CHAR(3)      NULL,
    detail_ciphertext LONGBLOB     NOT NULL COMMENT '差异快照密文，含四方比对结果',
    state             VARCHAR(24)  NOT NULL COMMENT 'OPEN/IN_REVIEW/RESOLVED/REJECTED',
    assignee_id       BINARY(16)   NULL,
    resolution_note   VARCHAR(1024) NULL,
    opened_at         DATETIME(6)  NOT NULL,
    closed_at         DATETIME(6)  NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    KEY idx_compensation_state (state, opened_at)
) ENGINE = InnoDB COMMENT '资金异常只能进补偿工单，禁止静默修正余额';

CREATE TABLE channel_statement_row (
    id                BINARY(16)   NOT NULL,
    channel           VARCHAR(24)  NOT NULL,
    statement_date    DATE         NOT NULL,
    out_trade_no      VARCHAR(64)  NOT NULL,
    channel_txn_id    VARCHAR(128) NOT NULL,
    amount_minor      BIGINT       NOT NULL,
    currency          CHAR(3)      NOT NULL,
    imported_at       DATETIME(6)  NOT NULL,
    reconcile_state   VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/MATCHED/DIFF',
    PRIMARY KEY (id),
    UNIQUE KEY uk_statement_row (channel, statement_date, out_trade_no)
) ENGINE = InnoDB COMMENT 'GLOBAL：每日渠道账单导入，对账第四方';

CREATE TABLE reconciliation_run (
    id                BINARY(16)   NOT NULL,
    run_date          DATE         NOT NULL,
    scope             VARCHAR(64)  NOT NULL,
    checked_count     BIGINT       NOT NULL DEFAULT 0,
    diff_count        BIGINT       NOT NULL DEFAULT 0,
    ledger_sum_minor  BIGINT       NULL,
    channel_sum_minor BIGINT       NULL,
    state             VARCHAR(16)  NOT NULL COMMENT 'RUNNING/SUCCEEDED/FAILED_WITH_DIFF',
    started_at        DATETIME(6)  NOT NULL,
    finished_at       DATETIME(6)  NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_recon_run (run_date, scope)
) ENGINE = InnoDB COMMENT 'GLOBAL append-only：对账结果留痕';

CREATE TABLE vip_subscription (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    account_id        BINARY(16)   NOT NULL,
    plan              VARCHAR(32)  NOT NULL,
    state             VARCHAR(16)  NOT NULL COMMENT 'ACTIVE/GRACE/CANCELLED/EXPIRED/REFUNDED',
    started_at        DATETIME(6)  NOT NULL,
    expires_at        DATETIME(6)  NOT NULL,
    auto_renew        TINYINT(1)   NOT NULL DEFAULT 0,
    payment_order_id  BINARY(16)   NULL COMMENT '续费与退款归属必须指向原支付订单',
    version           BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    KEY idx_vip_account (account_id, state)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE entitlement_grant (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    account_id        BINARY(16)   NOT NULL,
    kind              VARCHAR(24)  NOT NULL COMMENT 'AI_TOKEN/SCORE/PRIVILEGE',
    granted_minor     BIGINT       NOT NULL,
    consumed_minor    BIGINT       NOT NULL DEFAULT 0,
    business_event_id VARCHAR(160) NOT NULL,
    source_type       VARCHAR(24)  NOT NULL,
    source_id         BINARY(16)   NOT NULL,
    expires_at        DATETIME(6)  NULL,
    created_at        DATETIME(6)  NOT NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_entitlement_event (business_event_id),
    KEY idx_entitlement_account (account_id, kind)
) ENGINE = InnoDB COMMENT 'AI Token 与积分发放/回收的粒度幂等键';

CREATE TABLE operation_audit (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NULL,
    actor_id          BINARY(16)   NOT NULL,
    actor_role        VARCHAR(32)  NOT NULL,
    action            VARCHAR(64)  NOT NULL,
    target_type       VARCHAR(32)  NOT NULL,
    target_id         VARCHAR(64)  NULL COMMENT '被操作对象标识：UUIDv7 或稳定编码（如 school:100），审计必须能原样回放',
    before_summary_ciphertext LONGBLOB NULL,
    after_summary_ciphertext  LONGBLOB NULL,
    reason            VARCHAR(1024) NULL,
    approval_ref      VARCHAR(128) NULL,
    trace_id          VARCHAR(64)  NULL,
    ip_prefix         VARCHAR(64)  NULL COMMENT '只存 /24 前缀，PII 不落全 IP',
    occurred_at       DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_audit_actor (actor_id, occurred_at),
    KEY idx_audit_target (target_type, target_id, occurred_at),
    KEY idx_audit_tenant (tenant_id, occurred_at)
) ENGINE = InnoDB COMMENT 'append-only：管理端强制动作（退款/放款/封禁/审核）必须可查询';

CREATE TABLE security_event (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NULL,
    kind              VARCHAR(48)  NOT NULL COMMENT 'LOGIN_FAILED/TOKEN_REPLAY/MFA_MISSING/TENANT_FORGERY/CALLBACK_BAD_SIGNATURE/RATE_LIMIT_HIT',
    account_id        BINARY(16)   NULL,
    detail_ciphertext LONGBLOB     NULL,
    trace_id          VARCHAR(64)  NULL,
    occurred_at       DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_security_event (kind, occurred_at)
) ENGINE = InnoDB COMMENT 'append-only';

CREATE TABLE idempotency_record (
    scoped_key        VARCHAR(320) NOT NULL COMMENT 'actorId:action:Idempotency-Key',
    request_hash      CHAR(64)     NOT NULL COMMENT '同一键不同请求体必须拒绝（IDEMPOTENT_KEY_REUSED）',
    response_snapshot_ciphertext LONGBLOB NULL COMMENT '首次结果快照，重放时原样返回',
    created_at        DATETIME(6)  NOT NULL,
    expires_at        DATETIME(6)  NULL,
    PRIMARY KEY (scoped_key)
) ENGINE = InnoDB COMMENT '数据库为永久事实，Redis 只做热点加速';

CREATE TABLE rate_limit_bucket (
    id                BINARY(16)   NOT NULL,
    scope             VARCHAR(64)  NOT NULL COMMENT 'login/sms/publish/search/pay/refund/withdraw/admin',
    principal_hash    CHAR(64)     NOT NULL,
    tenant_id         BIGINT   NULL,
    capacity          INT          NOT NULL,
    refill_per_second DECIMAL(10,4) NOT NULL,
    tokens            DECIMAL(10,4) NOT NULL,
    updated_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_bucket (scope, principal_hash)
) ENGINE = InnoDB COMMENT '持久桶兜底，Redis 可用时走 Redis';
