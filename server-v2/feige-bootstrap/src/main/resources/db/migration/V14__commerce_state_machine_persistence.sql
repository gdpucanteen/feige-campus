-- =====================================================================================
-- V14 commerce 状态机持久化补齐（附录 B 6.3：发货/收货/退款/放款必须走状态机迁移）
--
-- 起因与 V9 相同：commerce 的聚合（SecondhandOrder/ErrandOrder/Reservation）按五轴状态机
-- 逐字段建模，而 V1 的表按"看起来够用的列"建。真要写 jOOQ 仓储时，
-- 订单号、金额与账户事实、时间线、库存计数在表里没有落点——CAS 写不进去，扫描无从谓词。
-- 本迁移只补落点，不改既有事实列的语义。
--
-- 组成：
--   A. ALTER secondhand_order / errand_order：补聚合字段的列；
--   B. 新表 trade_order_move：StateMove 审计（与 CAS 同事务写入，append-only）；
--   C. 新表 secondhand_order_arbitration：仲裁案 JSON 密文（聚合内值列表的 1:1 扩展行）；
--   D. 新表 secondhand_listing_reservation + secondhand_listing_stock：防超卖预约；
--   E. 新表 commerce_settlement_command：发往资金上下文的待结算命令（唯一键即幂等）；
--   F. 新表 commerce_command_claim：命令幂等（tryClaim/complete/abandon）；
--   G. 新表 commerce_order_counter：订单号发号器（条件占号，禁 MAX+1）。
-- =====================================================================================

-- ---------------------------------------------------------------- A1. secondhand_order
ALTER TABLE secondhand_order
    ADD COLUMN order_no           VARCHAR(64)  NOT NULL COMMENT '对外可读订单号，契约里不出现自增/二进制主键' AFTER id,
    ADD COLUMN item_title         VARCHAR(200) NOT NULL AFTER order_no,
    ADD COLUMN paid_minor         BIGINT       NOT NULL DEFAULT 0 COMMENT '实付金额；聚合不变量保证不得超过 amount_minor' AFTER amount_minor,
    ADD COLUMN payer_account_id   BINARY(16)   NULL COMMENT '买家付款账户（ledger_account.id）' AFTER currency,
    ADD COLUMN holding_account_id BINARY(16)   NULL COMMENT '平台担保持有账户' AFTER payer_account_id,
    ADD COLUMN paid_at            DATETIME(6)  NULL AFTER received_at,
    ADD COLUMN completed_at       DATETIME(6)  NULL AFTER paid_at,
    ADD COLUMN cancelled_at       DATETIME(6)  NULL AFTER completed_at,
    ADD COLUMN closed_at          DATETIME(6)  NULL AFTER cancelled_at,
    ADD UNIQUE KEY uk_sh_order_no (tenant_id, order_no);

-- ---------------------------------------------------------------- A2. errand_order
ALTER TABLE errand_order
    ADD COLUMN order_no             VARCHAR(64)  NOT NULL COMMENT '对外可读订单号' AFTER id,
    ADD COLUMN campus_id            BINARY(16)   NOT NULL COMMENT '订单所属校园' AFTER order_no,
    ADD COLUMN required_rider_tier  INT          NOT NULL DEFAULT 1 AFTER campus_id,
    ADD COLUMN distance_meters      INT          NOT NULL DEFAULT 0 AFTER required_rider_tier,
    ADD COLUMN service_window_start DATETIME(6)  NOT NULL AFTER distance_meters,
    ADD COLUMN service_window_end   DATETIME(6)  NOT NULL AFTER service_window_start,
    ADD COLUMN pickup_point         VARCHAR(255) NOT NULL AFTER service_window_end,
    ADD COLUMN deliver_to_point     VARCHAR(255) NOT NULL AFTER pickup_point,
    ADD COLUMN paid_minor           BIGINT       NOT NULL DEFAULT 0 AFTER fee_minor,
    ADD COLUMN refunded_minor       BIGINT       NOT NULL DEFAULT 0 AFTER paid_minor,
    ADD COLUMN payer_account_id     BINARY(16)   NULL AFTER refunded_minor,
    ADD COLUMN holding_account_id   BINARY(16)   NULL AFTER payer_account_id,
    ADD COLUMN rider_debit_minor    BIGINT       NULL COMMENT '骑手违约扣回金额；NULL 表示未声明违约' AFTER rider_income_minor,
    ADD COLUMN accepted_at          DATETIME(6)  NULL AFTER accept_deadline_at,
    ADD COLUMN picked_up_at         DATETIME(6)  NULL AFTER accepted_at,
    ADD COLUMN delivered_at         DATETIME(6)  NULL AFTER picked_up_at,
    ADD COLUMN completed_at         DATETIME(6)  NULL AFTER delivered_at,
    ADD COLUMN cancelled_at         DATETIME(6)  NULL AFTER completed_at,
    ADD UNIQUE KEY uk_errand_order_no (tenant_id, order_no);

-- ---------------------------------------------------------------- B. 状态迁移审计
CREATE TABLE trade_order_move (
    id                    BINARY(16)   NOT NULL,
    tenant_id             BIGINT       NOT NULL,
    aggregate_type        VARCHAR(32)  NOT NULL COMMENT 'secondhand_order/errand_order',
    aggregate_id          BINARY(16)   NOT NULL,
    action                VARCHAR(64)  NOT NULL,
    order_state_from      VARCHAR(32)  NOT NULL,
    order_state_to        VARCHAR(32)  NOT NULL,
    payment_state_from    VARCHAR(32)  NOT NULL,
    payment_state_to      VARCHAR(32)  NOT NULL,
    shipping_state_from   VARCHAR(32)  NULL COMMENT '跑腿订单不建模物流轴，允许 NULL',
    shipping_state_to     VARCHAR(32)  NULL,
    escrow_state_from     VARCHAR(32)  NULL COMMENT '跑腿订单不建模担保轴，允许 NULL',
    escrow_state_to       VARCHAR(32)  NULL,
    settlement_state_from VARCHAR(32)  NOT NULL,
    settlement_state_to   VARCHAR(32)  NOT NULL,
    operator_id           BINARY(16)   NOT NULL,
    operator_role         VARCHAR(32)  NOT NULL,
    reason                VARCHAR(512) NOT NULL,
    approval_ref          VARCHAR(128) NULL COMMENT '管理员/系统强制迁移的审批或裁决引用',
    moved_at              DATETIME(6)  NOT NULL,
    to_version            BIGINT       NOT NULL,
    trace_id              VARCHAR(64)  NULL,
    PRIMARY KEY (id),
    KEY idx_trade_move_aggregate (aggregate_type, aggregate_id, moved_at),
    KEY idx_trade_move_tenant (tenant_id, moved_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append-only：发货后为什么被退款、放款谁批的，由本表回答';

-- ---------------------------------------------------------------- C. 仲裁案值列表（1:1 扩展行）
CREATE TABLE secondhand_order_arbitration (
    order_id                BINARY(16)  NOT NULL,
    tenant_id               BIGINT      NOT NULL,
    arbitrations_ciphertext LONGBLOB    NOT NULL COMMENT 'ArbitrationCase 值列表 JSON 密文，AAD 绑定订单号',
    updated_at              DATETIME(6) NOT NULL,
    PRIMARY KEY (order_id),
    KEY idx_sh_arbitration_tenant (tenant_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：仲裁案是二手订单聚合内的值列表，随 CAS 同事务整列重写';

-- ---------------------------------------------------------------- D. 库存预约与计数
CREATE TABLE secondhand_listing_stock (
    listing_id BINARY(16)  NOT NULL,
    tenant_id  BIGINT      NOT NULL,
    available  INT         NOT NULL COMMENT '可预约余量；由发布/上下架流程写初值，预约只做条件增减',
    version    BIGINT      NOT NULL DEFAULT 1,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (listing_id),
    KEY idx_sh_stock_tenant (tenant_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：库存事实在 MySQL，Redis 只做热点加速';

CREATE TABLE secondhand_listing_reservation (
    id              BINARY(16)   NOT NULL,
    tenant_id       BIGINT       NOT NULL,
    listing_id      BINARY(16)   NOT NULL,
    order_id        BINARY(16)   NOT NULL,
    quantity        INT          NOT NULL,
    idempotency_key VARCHAR(320) NOT NULL,
    state           VARCHAR(16)  NOT NULL COMMENT 'ACTIVE/CONSUMED/RELEASED',
    expires_at      DATETIME(6)  NOT NULL COMMENT '预约 TTL，超时由超时任务调 release 归还',
    released_at     DATETIME(6)  NULL,
    release_reason  VARCHAR(128) NULL,
    created_at      DATETIME(6)  NOT NULL,
    updated_at      DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_reservation_order (listing_id, order_id),
    KEY idx_reservation_expiry (state, expires_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：下单到付款之间的显式预占，防超卖的唯一事实';

-- ---------------------------------------------------------------- E. 待结算命令（commerce → money）
CREATE TABLE commerce_settlement_command (
    business_event_id VARCHAR(160)  NOT NULL COMMENT '形如 <orderId>:ESCROW_RELEASE，唯一键即幂等',
    tenant_id         BIGINT        NOT NULL,
    kind              VARCHAR(32)   NOT NULL COMMENT '仅限 ESCROW_RELEASE/ESCROW_REFUND/RIDER_EARNING/RIDER_DEBIT',
    aggregate_type    VARCHAR(32)   NOT NULL,
    aggregate_id      BINARY(16)    NOT NULL,
    payer_account_id  BINARY(16)    NULL,
    payee_account_id  BINARY(16)    NULL,
    amount_minor      BIGINT        NOT NULL,
    currency          CHAR(3)       NOT NULL,
    state             VARCHAR(16)   NOT NULL COMMENT 'PENDING/APPLIED/REJECTED；REJECTED 可条件复位为 PENDING 重投',
    reject_reason     VARCHAR(256)  NULL,
    trace_id          VARCHAR(64)   NULL,
    requested_at      DATETIME(6)   NOT NULL,
    applied_at        DATETIME(6)   NULL,
    updated_at        DATETIME(6)   NOT NULL,
    PRIMARY KEY (business_event_id),
    KEY idx_settlement_command_state (state, requested_at),
    KEY idx_settlement_command_aggregate (aggregate_type, aggregate_id, kind)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：交易域通向资金域的唯一出口的落点，资金侧 worker 异步受理';

-- ---------------------------------------------------------------- F. 命令幂等
CREATE TABLE commerce_command_claim (
    scoped_key   VARCHAR(320) NOT NULL COMMENT 'actorId:action:Idempotency-Key 或 messageId 派生',
    actor_id     BINARY(16)   NOT NULL,
    tenant_id    BIGINT       NOT NULL,
    action       VARCHAR(64)  NOT NULL,
    result_id    BINARY(16)   NOT NULL COMMENT '预生成的聚合 ID：抢占成功即可对外返回',
    claimed_at   DATETIME(6)  NOT NULL,
    completed_at DATETIME(6)  NULL COMMENT 'NULL 表示执行中；abandon 只允许删未完成的行',
    PRIMARY KEY (scoped_key),
    KEY idx_command_claim_tenant (tenant_id, claimed_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：幂等事实永久在库，重放返回首次 result_id';

-- ---------------------------------------------------------------- G. 订单号发号器
CREATE TABLE commerce_order_counter (
    tenant_id  BIGINT       NOT NULL,
    channel    VARCHAR(16)  NOT NULL COMMENT 'SECONDHAND/ERRAND',
    next_value BIGINT       NOT NULL COMMENT '最近一次发出的序号；分配走 LAST_INSERT_ID 条件自增',
    updated_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (tenant_id, channel)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：发号器水位，禁 MAX+1 裸竞态';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only, pii_columns, retention_days, tenant_nullable_reason, owner_team, created_by_migration) VALUES
('trade_order_move',               'TENANT_OWNED', 'tenant_id', NULL,         1, NULL,                                 2555, NULL, 'commerce', 'V14__commerce_state_machine_persistence.sql'),
('secondhand_order_arbitration',   'TENANT_OWNED', 'tenant_id', NULL,         0, 'arbitrations_ciphertext',            2555, NULL, 'commerce', 'V14__commerce_state_machine_persistence.sql'),
('secondhand_listing_stock',       'TENANT_OWNED', 'tenant_id', NULL,         0, NULL,                                 NULL, NULL, 'commerce', 'V14__commerce_state_machine_persistence.sql'),
('secondhand_listing_reservation', 'TENANT_OWNED', 'tenant_id', NULL,         0, NULL,                                 400,  NULL, 'commerce', 'V14__commerce_state_machine_persistence.sql'),
('commerce_settlement_command',    'TENANT_OWNED', 'tenant_id', NULL,         0, NULL,                                 2555, NULL, 'commerce', 'V14__commerce_state_machine_persistence.sql'),
('commerce_command_claim',         'TENANT_OWNED', 'tenant_id', NULL,         0, NULL,                                 400,  NULL, 'commerce', 'V14__commerce_state_machine_persistence.sql'),
('commerce_order_counter',         'TENANT_OWNED', 'tenant_id', NULL,         0, NULL,                                 NULL, NULL, 'commerce', 'V14__commerce_state_machine_persistence.sql');
