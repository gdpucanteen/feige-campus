-- V37__errand_v4_fulfillment.sql
-- 跑腿履约 V4：状态词表迁移 + 策略快照/完成事实/证据/收货码/定位/异议/手机号窗口持久化。
--
-- 迁移顺序敏感（先数据后结构不行——新列要在数据迁移前存在才能写 backfill 事实，
-- 因此：A 加列 → B 存量状态值迁移（含按 trade_order_move 审计回溯完成方式）→ C 新表 → D 目录登记）。
--
-- 存量映射决策（不可考的事实一律显式打标，不伪装）：
--   CREATED → UNPAID；DELIVERED → DELIVERED_AWAITING_CONFIRMATION；
--   EXPIRED → CANCELLED + close_kind（EXPIRED_NO_PAYMENT / EXPIRED_NO_RIDER / RIDER_DEFAULT 按审计与骑手扣款事实区分）；
--   COMPLETED → COMPLETED_MANUAL / COMPLETED_ADMIN / COMPLETED_AUTO 按 trade_order_move 最后一次
--   'errand.complete' 的 operator_role 回溯（STUDENT→MANUAL；SCHOOL_ADMIN/PLATFORM_ADMIN/MODERATOR→ADMIN；
--   FINANCE_OPERATOR→AUTO，旧系统自动完结以 FINANCE_OPERATOR 身份执行）；无审计行 → COMPLETED_AUTO。
--   所有回溯出的完成事实 backfilled=1，进入后台核查队列（不假装原始方式可考）。
--   历史 CANCELLED → close_kind=USER_CANCEL（旧行未记录区分，ADMIN_CANCEL 不可考，显式从简）。
--   历史 DELIVERED 行回填 auto_complete_deadline_at = delivered_at + 48h（迁移时点默认值）。

-- ---------------------------------------------------------------- A0. 状态列扩容
-- 'DELIVERED_AWAITING_CONFIRMATION' 31 字符放不进 V1 的 VARCHAR(24)：先扩容再迁移数据。
ALTER TABLE errand_order
    MODIFY COLUMN order_state VARCHAR(48) NOT NULL COMMENT 'V4 词表 UNPAID/PAID/ACCEPTED/PICKED_UP/DELIVERED_AWAITING_CONFIRMATION/COMPLETED_MANUAL/COMPLETED_AUTO/COMPLETED_ADMIN/CANCELLED/DISPUTED/POST_COMPLETION_DISPUTE';

-- ---------------------------------------------------------------- A. errand_order V4 列
ALTER TABLE errand_order
    ADD COLUMN policy_version             INT          NOT NULL DEFAULT 1 COMMENT '履约策略快照版本（配置发布版本）',
    ADD COLUMN pickup_evidence_req        VARCHAR(16)  NOT NULL DEFAULT 'REQUIRED' COMMENT 'PICKUP 证据策略 REQUIRED/OPTIONAL/DISABLED',
    ADD COLUMN pickup_evidence_min        INT          NOT NULL DEFAULT 1,
    ADD COLUMN pickup_evidence_max        INT          NOT NULL DEFAULT 3,
    ADD COLUMN delivery_evidence_req      VARCHAR(16)  NOT NULL DEFAULT 'REQUIRED' COMMENT 'DELIVERY 证据策略 REQUIRED/OPTIONAL/DISABLED',
    ADD COLUMN delivery_evidence_min      INT          NOT NULL DEFAULT 1,
    ADD COLUMN delivery_evidence_max      INT          NOT NULL DEFAULT 3,
    ADD COLUMN phone_visible_minutes      INT          NOT NULL DEFAULT 30 COMMENT '完成后手机号继续展示分钟数（快照）',
    ADD COLUMN auto_complete_hours        INT          NOT NULL DEFAULT 48 COMMENT '待确认自动完结时长（快照，小时）',
    ADD COLUMN receipt_code_max_attempts  INT          NOT NULL DEFAULT 5 COMMENT '收货码错误上限（快照，3–10）',
    ADD COLUMN evidence_retention_days    INT          NOT NULL DEFAULT 180 COMMENT '证据保留天数（快照）',
    ADD COLUMN post_sale_window_days      INT          NOT NULL DEFAULT 7 COMMENT '自动完结后售后期天数（快照）',
    ADD COLUMN risk_exempt                TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '风控明确豁免（随快照冻结）',
    ADD COLUMN auto_complete_deadline_at  DATETIME(6)  NULL COMMENT '送达时按快照计算的自动完结截止（服务端时钟）',
    ADD COLUMN auto_completion_block_reason VARCHAR(32) NOT NULL DEFAULT 'NONE' COMMENT '最近一次自动完结资格评估阻断原因',
    ADD COLUMN risk_level                 VARCHAR(16)  NOT NULL DEFAULT 'LOW' COMMENT 'LOW/MEDIUM/HIGH/CRITICAL',
    ADD COLUMN close_kind                 VARCHAR(32)  NULL COMMENT 'USER_CANCEL/ADMIN_CANCEL/EXPIRED_NO_PAYMENT/EXPIRED_NO_RIDER/RIDER_DEFAULT（仅 CANCELLED）',
    ADD COLUMN completion_method          VARCHAR(32)  NULL COMMENT '完成方式镜像（列表筛选；权威在 errand_completion_fact）',
    ADD COLUMN completion_backfilled      TINYINT(1)   NOT NULL DEFAULT 0,
    ADD COLUMN dispute_status             VARCHAR(16)  NOT NULL DEFAULT 'NONE' COMMENT '当前争议状态镜像 NONE/OPEN/RESOLVED/REJECTED',
    ADD COLUMN dispute_kind               VARCHAR(24)  NULL COMMENT 'AWAITING_CONFIRMATION/POST_SALE',
    ADD COLUMN dispute_opened_at          DATETIME(6)  NULL,
    ADD COLUMN dispute_opened_by          BINARY(16)   NULL,
    ADD COLUMN dispute_category           VARCHAR(32)  NULL,
    ADD COLUMN dispute_resolved_at        DATETIME(6)  NULL,
    ADD COLUMN dispute_resolved_by        BINARY(16)   NULL,
    ADD COLUMN phone_hidden_at            DATETIME(6)  NULL COMMENT '手机号窗口关闭时刻（回执落定）',
    ADD KEY idx_errand_auto_complete (order_state, auto_complete_deadline_at),
    ADD KEY idx_errand_block_reason (tenant_id, order_state, auto_completion_block_reason),
    ADD KEY idx_errand_completion_method (tenant_id, completion_method);

-- ---------------------------------------------------------------- B. 存量状态值迁移
UPDATE errand_order SET order_state = 'UNPAID' WHERE order_state = 'CREATED';
UPDATE errand_order SET order_state = 'DELIVERED_AWAITING_CONFIRMATION' WHERE order_state = 'DELIVERED';

-- EXPIRED 折叠：按骑手扣款与审计动作区分三种关闭原因
UPDATE errand_order o
SET o.order_state = 'CANCELLED',
    o.close_kind = CASE
        WHEN o.rider_id IS NOT NULL AND o.rider_debit_minor IS NOT NULL THEN 'RIDER_DEFAULT'
        WHEN EXISTS (SELECT 1 FROM trade_order_move m
                     WHERE m.aggregate_type = 'errand_order' AND m.aggregate_id = o.id
                       AND m.action = 'errand.expire'
                       AND m.order_state_from IN ('ACCEPTED', 'PICKED_UP', 'DELIVERED')) THEN 'RIDER_DEFAULT'
        WHEN EXISTS (SELECT 1 FROM trade_order_move m
                     WHERE m.aggregate_type = 'errand_order' AND m.aggregate_id = o.id
                       AND m.action = 'errand.expire'
                       AND m.order_state_from = 'CREATED') THEN 'EXPIRED_NO_PAYMENT'
        WHEN o.rider_id IS NOT NULL THEN 'RIDER_DEFAULT'
        ELSE 'EXPIRED_NO_RIDER'
    END
WHERE o.order_state = 'EXPIRED';

-- 历史 CANCELLED：旧行未区分发起者，从简 USER_CANCEL（审计有 errand.cancel 的管理员角色行时可辨，
-- 但旧数据无果列；显式记 USER_CANCEL 并接受这一不可考性，后台可按审计复核）。
UPDATE errand_order SET close_kind = 'USER_CANCEL' WHERE order_state = 'CANCELLED' AND close_kind IS NULL;

-- COMPLETED 拆分：按 trade_order_move 最后一次 errand.complete 的操作者角色回溯
UPDATE errand_order o
JOIN (
    SELECT m.aggregate_id, m.operator_role
    FROM trade_order_move m
    JOIN (
        SELECT aggregate_id, MAX(moved_at) AS last_at
        FROM trade_order_move
        WHERE aggregate_type = 'errand_order' AND action = 'errand.complete'
          AND order_state_to = 'COMPLETED'
        GROUP BY aggregate_id
    ) last ON last.aggregate_id = m.aggregate_id AND last.last_at = m.moved_at
    WHERE m.aggregate_type = 'errand_order' AND m.action = 'errand.complete'
) done ON done.aggregate_id = o.id
SET o.order_state = CASE done.operator_role
        WHEN 'STUDENT' THEN 'COMPLETED_MANUAL'
        WHEN 'SCHOOL_ADMIN' THEN 'COMPLETED_ADMIN'
        WHEN 'PLATFORM_ADMIN' THEN 'COMPLETED_ADMIN'
        WHEN 'MODERATOR' THEN 'COMPLETED_ADMIN'
        ELSE 'COMPLETED_AUTO'
    END,
    o.completion_backfilled = 1
WHERE o.order_state = 'COMPLETED';

-- 无审计行的历史完成单：默认 SYSTEM_AUTO_CONFIRM（超时驱动为主路径），打回填标
UPDATE errand_order
SET order_state = 'COMPLETED_AUTO',
    completion_backfilled = 1
WHERE order_state = 'COMPLETED';

-- 历史 DELIVERED_AWAITING_CONFIRMATION：按迁移时点默认 48h 回填自动完结截止
UPDATE errand_order
SET auto_complete_deadline_at = DATE_ADD(delivered_at, INTERVAL 48 HOUR)
WHERE order_state = 'DELIVERED_AWAITING_CONFIRMATION' AND auto_complete_deadline_at IS NULL;

-- 历史完成方式镜像列回填（权威事实在下一节插入 errand_completion_fact）
UPDATE errand_order
SET completion_method = CASE order_state
        WHEN 'COMPLETED_MANUAL' THEN 'RIDER_RECEIPT_CODE'
        WHEN 'COMPLETED_ADMIN' THEN 'ADMIN_MANUAL'
        WHEN 'COMPLETED_AUTO' THEN 'SYSTEM_AUTO_CONFIRM'
        ELSE NULL
    END
WHERE order_state IN ('COMPLETED_MANUAL', 'COMPLETED_ADMIN', 'COMPLETED_AUTO');

-- ---------------------------------------------------------------- C. 完成事实（存量回填）
-- 唯一完成事实表：一个订单只有一条（PK order_id）。append-only，禁止 UPDATE。
CREATE TABLE errand_completion_fact (
    order_id         BINARY(16)   NOT NULL,
    tenant_id        BIGINT       NOT NULL,
    method           VARCHAR(32)  NOT NULL COMMENT 'RIDER_RECEIPT_CODE/SYSTEM_AUTO_CONFIRM/ADMIN_MANUAL',
    operator_id      BINARY(16)   NOT NULL COMMENT '完成操作者（骑手/系统账号/管理员）',
    operator_kind    VARCHAR(16)  NOT NULL COMMENT 'RIDER/SYSTEM/ADMIN/PUBLISHER（回填行 best-effort）',
    completed_at     DATETIME(6)  NOT NULL,
    order_version    BIGINT       NOT NULL COMMENT '完成时刻的订单版本',
    evidence_summary VARCHAR(255) NULL COMMENT '前置证据/定位摘要，不含敏感原文',
    job_id           VARCHAR(64)  NULL COMMENT '自动完结任务标识（仅 SYSTEM_AUTO_CONFIRM）',
    backfilled       TINYINT(1)   NOT NULL DEFAULT 0 COMMENT 'V37 存量回溯标记',
    created_at       DATETIME(6)  NOT NULL,
    PRIMARY KEY (order_id),
    KEY idx_completion_tenant_method (tenant_id, method, completed_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append-only：跑腿完成事实，写入后不可改写';

INSERT INTO errand_completion_fact
    (order_id, tenant_id, method, operator_id, operator_kind, completed_at, order_version,
     evidence_summary, job_id, backfilled, created_at)
SELECT o.id,
       o.tenant_id,
       o.completion_method,
       COALESCE(m.operator_id, o.id),
       CASE o.completion_method
           WHEN 'ADMIN_MANUAL' THEN 'ADMIN'
           WHEN 'SYSTEM_AUTO_CONFIRM' THEN 'SYSTEM'
           ELSE 'PUBLISHER'
       END,
       o.completed_at,
       o.version,
       'V37 legacy backfill: completion method derived from trade_order_move operator role',
       NULL,
       1,
       UTC_TIMESTAMP(6)
FROM errand_order o
LEFT JOIN trade_order_move m
    ON m.aggregate_type = 'errand_order'
   AND m.aggregate_id = o.id
   AND m.action = 'errand.complete'
   AND m.moved_at = (SELECT MAX(m2.moved_at) FROM trade_order_move m2
                     WHERE m2.aggregate_type = 'errand_order' AND m2.aggregate_id = o.id
                       AND m2.action = 'errand.complete')
WHERE o.completion_method IS NOT NULL
  AND o.completion_backfilled = 1;

-- ---------------------------------------------------------------- D. 阶段证据
-- 一行一媒体：归属校验（uploaded_by + tenant + order）在应用服务；hash 供事后比对。
CREATE TABLE errand_evidence (
    id            BINARY(16)   NOT NULL,
    tenant_id     BIGINT       NOT NULL,
    order_id      BINARY(16)   NOT NULL,
    stage         VARCHAR(16)  NOT NULL COMMENT 'PICKUP/DELIVERY',
    media_id      BINARY(16)   NOT NULL COMMENT 'media_object 引用（本体与 ACL 在媒体上下文）',
    uploaded_by   BINARY(16)   NOT NULL,
    captured_at   DATETIME(6)  NULL COMMENT '客户端声明拍摄时刻（现场拍摄开启时校验新鲜度）',
    media_sha256  CHAR(64)     NULL,
    review_status VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/ACCEPTED/REJECTED/EXPIRED',
    reject_reason VARCHAR(255) NULL,
    visibility    VARCHAR(16)  NOT NULL DEFAULT 'PARTICIPANTS' COMMENT 'PARTICIPANTS/ADMIN',
    expires_at    DATETIME(6)  NULL COMMENT '保留到期（按订单快照）',
    version       BIGINT       NOT NULL DEFAULT 1,
    created_at    DATETIME(6)  NOT NULL,
    updated_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_errand_evidence_media (order_id, media_id),
    KEY idx_errand_evidence_tenant (tenant_id, stage, review_status),
    KEY idx_errand_evidence_order (order_id, stage)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：跑腿阶段证据；策略随订单快照，REJECTED 只补拍不覆盖';

-- ---------------------------------------------------------------- E. 收货码（哈希校验 + 字段级密文展示）
-- 双轨事实：code_hash（BCrypt，constant-time 校验用）+ code_ciphertext（AES-GCM 字段级加密，
-- AAD 绑 order_id，供下单用户在窗口内"查看收货码"）。骑手/管理员端点永不解密；重置重新生成并只对
-- 发布者端点可见。已登记 pii_columns（见目录登记段），脱敏门禁覆盖该列。
CREATE TABLE errand_receipt_code (
    order_id        BINARY(16)     NOT NULL,
    tenant_id       BIGINT         NOT NULL,
    code_hash       CHAR(60)       NOT NULL COMMENT 'BCrypt 哈希；比对 constant-time，失败只返回剩余次数',
    code_salt       CHAR(32)       NOT NULL COMMENT '生成参数版本（BCrypt 自带盐）',
    code_ciphertext VARBINARY(512) NULL COMMENT '字段级加密的展示用密文（AAD=order:<id>:receipt-code）',
    max_attempts    INT            NOT NULL COMMENT '生成时按订单快照冻结',
    attempts        INT            NOT NULL DEFAULT 0,
    locked_until    DATETIME(6)    NULL,
    reset_count     INT            NOT NULL DEFAULT 0,
    last_attempt_at DATETIME(6)    NULL,
    generated_at    DATETIME(6)    NOT NULL,
    version         BIGINT         NOT NULL DEFAULT 1,
    updated_at      DATETIME(6)    NOT NULL,
    PRIMARY KEY (order_id),
    KEY idx_receipt_locked (tenant_id, locked_until)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：四位收货码事实；骑手/管理员不可读原码，展示走发布者专用端点';

-- ---------------------------------------------------------------- F. 定位轨迹（精确坐标）
-- 坐标列不使用 *_ciphertext 命名（应用层按 viewer 控制精度与可见性，见手机号窗口同款口径）；
-- 保留到期由清理任务删除坐标列（匿名化保留状态事实）。
CREATE TABLE errand_location_track (
    order_id              BINARY(16)    NOT NULL,
    tenant_id             BIGINT        NOT NULL,
    rider_id              BINARY(16)    NOT NULL,
    consent_version       INT           NOT NULL,
    consent_text_version  VARCHAR(32)   NOT NULL,
    consented_at          DATETIME(6)   NOT NULL,
    first_lat             DECIMAL(9, 6) NULL,
    first_lng             DECIMAL(9, 6) NULL,
    first_accuracy_m      INT           NULL,
    first_captured_at     DATETIME(6)   NULL,
    last_lat              DECIMAL(9, 6) NULL,
    last_lng              DECIMAL(9, 6) NULL,
    last_accuracy_m       INT           NULL,
    last_captured_at      DATETIME(6)   NULL,
    status                VARCHAR(24)   NOT NULL COMMENT 'CONSENT_REQUIRED/ACTIVE/STALE/JUMP_DETECTED/NETWORK_UNAVAILABLE/STOPPED',
    anomaly_reason        VARCHAR(64)   NULL,
    last_report_at        DATETIME(6)   NULL,
    retention_expires_at  DATETIME(6)   NOT NULL COMMENT '到期删除坐标（按租户配置）',
    version               BIGINT        NOT NULL DEFAULT 1,
    updated_at            DATETIME(6)   NOT NULL,
    PRIMARY KEY (order_id),
    KEY idx_location_tenant_status (tenant_id, status, updated_at),
    KEY idx_location_retention (retention_expires_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：跑腿定位同意与首点/末点事实；履约结束后按保留期删除坐标';

-- ---------------------------------------------------------------- G. 争议与售后
CREATE TABLE errand_dispute (
    id             BINARY(16)   NOT NULL,
    tenant_id      BIGINT       NOT NULL,
    order_id       BINARY(16)   NOT NULL,
    kind           VARCHAR(24)  NOT NULL COMMENT 'AWAITING_CONFIRMATION/POST_SALE',
    category       VARCHAR(32)  NOT NULL,
    description    VARCHAR(500) NOT NULL,
    opened_by      BINARY(16)   NOT NULL,
    opened_at      DATETIME(6)  NOT NULL,
    status         VARCHAR(16)  NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/RESOLVED/REJECTED',
    resolution     VARCHAR(500) NULL,
    resolved_at    DATETIME(6)  NULL,
    resolved_by    BINARY(16)   NULL,
    version        BIGINT       NOT NULL DEFAULT 1,
    updated_at     DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_errand_dispute_order_kind (order_id, kind),
    KEY idx_errand_dispute_tenant (tenant_id, status, opened_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：跑腿用户异议与售后争议；不改写完成事实';

-- ---------------------------------------------------------------- H. 手机号展示窗口
CREATE TABLE errand_phone_window (
    order_id      BINARY(16)   NOT NULL,
    tenant_id     BIGINT       NOT NULL,
    audience      VARCHAR(16)  NOT NULL DEFAULT 'PARTICIPANTS' COMMENT '可见对象（履约期参与方）',
    visible_from  DATETIME(6)  NOT NULL,
    visible_until DATETIME(6)  NOT NULL COMMENT '完成后窗口（按订单快照分钟数）',
    hidden_reason VARCHAR(64)  NULL COMMENT 'WINDOW_EXPIRED/ADMIN_FROZEN',
    version       BIGINT       NOT NULL DEFAULT 1,
    updated_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (order_id),
    KEY idx_phone_window_until (tenant_id, visible_until)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：跑腿真实手机号展示窗口；管理员敏感查看走审计';

-- ---------------------------------------------------------------- I. 目录登记
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('errand_completion_fact', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V37__errand_v4_fulfillment.sql'),
    ('errand_evidence', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     180, NULL, 'commerce', 'V37__errand_v4_fulfillment.sql'),
    ('errand_receipt_code', 'TENANT_OWNED', 'tenant_id', NULL, 0, 'code_ciphertext',
     365, NULL, 'commerce', 'V37__errand_v4_fulfillment.sql'),
    ('errand_location_track', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     30, NULL, 'commerce', 'V37__errand_v4_fulfillment.sql'),
    ('errand_dispute', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     1095, NULL, 'commerce', 'V37__errand_v4_fulfillment.sql'),
    ('errand_phone_window', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     365, NULL, 'commerce', 'V37__errand_v4_fulfillment.sql');
