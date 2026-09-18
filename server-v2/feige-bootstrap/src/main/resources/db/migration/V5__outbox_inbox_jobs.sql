-- =====================================================================================
-- V5 可靠事件与任务平台（主执行文档 附录A §5.4 / 附录B Task 6）
--
-- outbox_event 与业务事实同事务提交；publisher 用租约抢占，避免多副本重复投递。
-- inbox_event 是消费幂等的永久事实（Redis 只做热点去重，TTL 到期不得导致重复处理）。
-- payment_callback_inbox 先落原始回调再验签判定，渠道重试窗口内可完整重放。
-- =====================================================================================

CREATE TABLE outbox_event (
    id                    BINARY(16)     NOT NULL,
    event_id              CHAR(36)       NOT NULL COMMENT 'UUIDv7 字符串，消费者幂等键',
    event_type            VARCHAR(64)    NOT NULL,
    event_version         INT            NOT NULL,
    aggregate_type        VARCHAR(48)    NOT NULL,
    aggregate_id          VARCHAR(64)    NOT NULL,
    tenant_id             BIGINT     NULL,
    trace_id              VARCHAR(64)    NULL,
    producer              VARCHAR(32)    NOT NULL,
    queue_name            VARCHAR(64)    NOT NULL COMMENT '按 EventKind.category 路由，资金队列独立',
    priority              VARCHAR(16)    NOT NULL COMMENT 'CRITICAL/HIGH/NORMAL/LOW',
    payload_ciphertext    LONGBLOB       NOT NULL COMMENT '事件负载密文，PII 不得进 MQ 明文',
    payload_hash          CHAR(64)       NOT NULL,
    status                VARCHAR(16)    NOT NULL COMMENT 'PENDING/PUBLISHING/PUBLISHED/FAILED/DEAD',
    attempts              INT            NOT NULL DEFAULT 0,
    next_retry_at         DATETIME(6)    NOT NULL,
    lease_owner           VARCHAR(64)    NULL,
    lease_until           DATETIME(6)    NULL,
    last_error            VARCHAR(1024)  NULL,
    created_at            DATETIME(6)    NOT NULL,
    published_at          DATETIME(6)    NULL,
    version               BIGINT         NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_outbox_event_id (event_id),
    KEY idx_outbox_ready (status, next_retry_at, priority),
    KEY idx_outbox_aggregate (aggregate_type, aggregate_id, created_at),
    KEY idx_outbox_lease (lease_until, status)
) ENGINE = InnoDB COMMENT 'GLOBAL：与业务事实同事务；租约 + 指数退避 + 死信';

CREATE TABLE inbox_event (
    event_id              CHAR(36)       NOT NULL,
    consumer_group        VARCHAR(64)    NOT NULL,
    event_type            VARCHAR(64)    NOT NULL,
    aggregate_type        VARCHAR(48)    NOT NULL,
    aggregate_id          VARCHAR(64)    NOT NULL,
    payload_hash          CHAR(64)       NOT NULL COMMENT '同 eventId 不同 payload 必须告警（重放被篡改）',
    state                 VARCHAR(16)    NOT NULL COMMENT 'RECEIVED/PROCESSED/FAILED',
    first_seen_at         DATETIME(6)    NOT NULL,
    processed_at          DATETIME(6)    NULL,
    attempts              INT            NOT NULL DEFAULT 0,
    result_summary        VARCHAR(512)   NULL,
    trace_id              VARCHAR(64)    NULL,
    PRIMARY KEY (event_id, consumer_group),
    KEY idx_inbox_state (state, first_seen_at)
) ENGINE = InnoDB COMMENT 'GLOBAL：消费幂等永久事实，禁止业务字段拼接 message id';

CREATE TABLE payment_callback_inbox (
    id                    BINARY(16)     NOT NULL,
    channel               VARCHAR(24)    NOT NULL COMMENT 'WECHAT/TIANQUE/VIRTUAL',
    notification_id       VARCHAR(128)   NOT NULL COMMENT '渠道通知 ID，同 ID 重复投递只处理一次',
    out_trade_no          VARCHAR(64)    NULL,
    transaction_id        VARCHAR(128)   NULL,
    amount_minor          BIGINT         NULL,
    currency              CHAR(3)        NULL,
    merchant_id           VARCHAR(64)    NULL,
    raw_ciphertext        LONGBLOB       NOT NULL COMMENT '原始回调体密文，争议核验唯一依据',
    signature_verified    TINYINT(1)     NOT NULL DEFAULT 0,
    decrypt_state         VARCHAR(16)    NOT NULL COMMENT 'OK/BAD_SIGNATURE/BAD_DECRYPT/UNKNOWN_MERCHANT',
    process_state         VARCHAR(24)    NOT NULL COMMENT 'RECEIVED/APPLIED/DUPLICATE/REJECTED/MANUAL',
    payment_order_id      BINARY(16)     NULL,
    replay_of             BINARY(16)     NULL,
    received_at           DATETIME(6)    NOT NULL,
    processed_at          DATETIME(6)    NULL,
    trace_id              VARCHAR(64)    NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_callback_notification (channel, notification_id),
    KEY idx_callback_state (process_state, received_at),
    KEY idx_callback_order (payment_order_id)
) ENGINE = InnoDB COMMENT 'GLOBAL append-only：回调只能重放，不能人工重复点击业务接口';

CREATE TABLE dead_letter_event (
    id                    BINARY(16)     NOT NULL,
    source_table          VARCHAR(32)    NOT NULL COMMENT 'OUTBOX/INBOX/MQ',
    event_id              CHAR(36)       NOT NULL,
    event_type            VARCHAR(64)    NOT NULL,
    consumer_group        VARCHAR(64)    NULL,
    payload_ciphertext    LONGBLOB       NOT NULL,
    error_class           VARCHAR(128)   NOT NULL,
    error_message         VARCHAR(1024)  NOT NULL,
    attempts              INT            NOT NULL,
    first_failed_at       DATETIME(6)    NOT NULL,
    state                 VARCHAR(16)    NOT NULL COMMENT 'OPEN/REPLAYING/RESOLVED/ABANDONED',
    replayed_by           BINARY(16)     NULL COMMENT '资金事件重放必须人工授权',
    replayed_at           DATETIME(6)    NULL,
    PRIMARY KEY (id),
    KEY idx_dlq_state (state, first_failed_at)
) ENGINE = InnoDB COMMENT 'GLOBAL：死信不得静默丢弃';

CREATE TABLE durable_job (
    id                    BINARY(16)     NOT NULL,
    job_type              VARCHAR(64)    NOT NULL COMMENT 'GATEWAY_CHARGE/SETTLEMENT_APPLY/REFUND_SUBMIT/LEDGER_VERIFY/ES_REBUILD/AUTO_RECEIVE/TIMEOUT_CLOSE/ROTATION_AUDIT',
    business_key          VARCHAR(190)   NOT NULL COMMENT '同一业务动作只有一个任务；唯一键即幂等',
    tenant_id             BIGINT     NULL,
    payload_ciphertext    LONGBLOB       NULL,
    state                 VARCHAR(16)    NOT NULL COMMENT 'READY/RUNNING/RETRY/SUCCEEDED/FAILED/BLOCKED',
    run_after             DATETIME(6)    NOT NULL,
    attempts              INT            NOT NULL DEFAULT 0,
    max_attempts          INT            NOT NULL DEFAULT 8,
    cursor_value          VARCHAR(190)   NULL COMMENT '游标式批处理断点',
    batch_size            INT            NOT NULL DEFAULT 200,
    lease_owner           VARCHAR(64)    NULL,
    lease_until           DATETIME(6)    NULL,
    timeout_seconds       INT            NOT NULL DEFAULT 60,
    last_error            VARCHAR(1024)  NULL,
    trace_id              VARCHAR(64)    NULL,
    created_at            DATETIME(6)    NOT NULL,
    updated_at            DATETIME(6)    NOT NULL,
    finished_at           DATETIME(6)    NULL,
    version               BIGINT         NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_job_business_key (job_type, business_key),
    KEY idx_job_ready (state, run_after),
    KEY idx_job_lease (lease_until, state)
) ENGINE = InnoDB COMMENT 'GLOBAL：所有外部调用与批处理的任务化入口，替代 afterCommit';

CREATE TABLE job_run_history (
    id                    BINARY(16)     NOT NULL,
    job_id                BINARY(16)     NOT NULL,
    runner                VARCHAR(64)    NOT NULL,
    outcome               VARCHAR(16)    NOT NULL COMMENT 'SUCCEEDED/FAILED/TIMEOUT/RETRYING',
    duration_ms           BIGINT         NOT NULL,
    rows_processed        INT            NOT NULL DEFAULT 0,
    error_class           VARCHAR(128)   NULL,
    started_at            DATETIME(6)    NOT NULL,
    PRIMARY KEY (id),
    KEY idx_job_history (job_id, started_at)
) ENGINE = InnoDB COMMENT 'GLOBAL append-only：任务失败可审计，不得静默降级';

CREATE TABLE event_replay_request (
    id                    BINARY(16)     NOT NULL,
    scope_kind            VARCHAR(24)    NOT NULL COMMENT 'EVENT_ID/AGGREGATE/TENANT/TIME_RANGE',
    scope_criterion       VARCHAR(512)   NOT NULL,
    dry_run               TINYINT(1)     NOT NULL DEFAULT 1,
    money_event           TINYINT(1)     NOT NULL DEFAULT 0 COMMENT '资金事件必须人工授权才能非 dry-run',
    applicant_id          BINARY(16)     NOT NULL,
    approver_id           BINARY(16)     NULL,
    state                 VARCHAR(16)    NOT NULL COMMENT 'REQUESTED/APPROVED/RUNNING/DONE/REJECTED',
    created_at            DATETIME(6)    NOT NULL,
    finished_at           DATETIME(6)    NULL,
    PRIMARY KEY (id),
    KEY idx_replay_state (state, created_at)
) ENGINE = InnoDB COMMENT 'GLOBAL：重放必须显式授权并留痕';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES
('outbox_event',            'GLOBAL', NULL, NULL, 0, 'payload_ciphertext',      400,  '事件按 aggregate/租户/时间范围重放，tenant_id 只做路由与筛选', 'platform', 'V5__outbox_inbox_jobs.sql'),
('inbox_event',             'GLOBAL', NULL, NULL, 0, 'result_summary',          2555, '消费事实必须永久可追溯，不按租户收窄',                        'platform', 'V5__outbox_inbox_jobs.sql'),
('payment_callback_inbox',  'GLOBAL', NULL, NULL, 1, 'raw_ciphertext,out_trade_no,transaction_id', 2555, '回调是渠道原始事实，必须跨校可查',       'money',    'V5__outbox_inbox_jobs.sql'),
('dead_letter_event',       'GLOBAL', NULL, NULL, 0, 'payload_ciphertext',      400,  NULL,                                                        'platform', 'V5__outbox_inbox_jobs.sql'),
('durable_job',             'GLOBAL', NULL, NULL, 0, 'payload_ciphertext',      400,  '任务按 job_type+business_key 全局唯一',                     'platform', 'V5__outbox_inbox_jobs.sql'),
('job_run_history',         'GLOBAL', NULL, NULL, 1, NULL,                      400,  NULL,                                                        'platform', 'V5__outbox_inbox_jobs.sql'),
('event_replay_request',    'GLOBAL', NULL, NULL, 0, 'scope_criterion',         2555, '重放授权记录属于审计事实',                                  'platform', 'V5__outbox_inbox_jobs.sql');
