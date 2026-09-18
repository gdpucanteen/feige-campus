-- =====================================================================================
-- V2 数据库基线（主执行文档 附录B Task 3 / 附录A §7）
--
-- 目标库：feige_campus_v2 —— 全新空库安装，绝不在旧库上叠加。
-- 约定：
--   * 主键 id 一律 BINARY(16)，存 UUIDv7 的大端字节序（前 48 位为创建毫秒时间戳），
--     因此 BINARY(16) 的字典序 == 时间序，可直接作为游标分页的排序键。
--   * tenant_id 只出现在 TENANT_OWNED 表；GLOBAL 表不得有该列（V2__schema_catalog.sql 逐表登记，
--     scripts/v2/check-schema-catalog.mjs 强制校验）。
--   * 所有业务聚合带 version（乐观锁 CAS）；所有时间列为 UTC DATETIME(6)。
--   * 软删除用 deleted_at（IS NULL 表示存在），账务与审计事实表禁止 DELETE：
--     不建外键级联删除，且不带 deleted_at（append-only）。
--   * 金额一律 BIGINT（分）+ CHAR(3) 币种，禁止浮点列。
-- =====================================================================================

-- ------------------------------------------------------------------ 身份 / 租户 / 认证
CREATE TABLE school (
    id                          BIGINT         NOT NULL COMMENT '数字租户 ID：跨环境稳定，是 tenant_id 的取值域',
    code                        VARCHAR(64)    NOT NULL COMMENT '学校稳定编码，跨环境一致，供 ETL 对齐',
    name                        VARCHAR(128)   NOT NULL,
    status                      VARCHAR(16)    NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/DISABLED',
    student_verification_enabled TINYINT(1)    NOT NULL DEFAULT 0,
    access_policy_mode          VARCHAR(32)    NOT NULL DEFAULT 'OFF' COMMENT 'OFF/VERIFIED_ONLY/VERIFIED_SAME_SCHOOL',
    policy_version              BIGINT         NOT NULL DEFAULT 1 COMMENT '每次策略变更 +1，缓存 key 与 ES filter 必带',
    created_at                  DATETIME(6)    NOT NULL,
    updated_at                  DATETIME(6)    NOT NULL,
    deleted_at                  DATETIME(6)    NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_school_code (code)
) ENGINE = InnoDB COMMENT 'GLOBAL 表：学校是租户本身，不按 tenant_id 收窄';

CREATE TABLE account (
    id                BINARY(16)   NOT NULL,
    home_school_id    BIGINT   NULL COMMENT '账号归属学校；不等于当前浏览租户',
    status            VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/DISABLED/DELETED',
    display_name      VARCHAR(64)  NOT NULL,
    phone_ciphertext  VARBINARY(512) NULL COMMENT '字段级加密，密文不出仓储层',
    phone_hmac_index  CHAR(64)     NULL COMMENT 'HMAC-SHA256 十六进制，用于精确查找而非模糊查询',
    password_version  BIGINT       NOT NULL DEFAULT 1 COMMENT '改密即 +1，旧 token 立即失效',
    tenant_version    BIGINT       NOT NULL DEFAULT 1 COMMENT '学校关系版本，切校/撤权即 +1',
    mfa_enabled       TINYINT(1)   NOT NULL DEFAULT 0,
    created_at        DATETIME(6)  NOT NULL,
    updated_at        DATETIME(6)  NOT NULL,
    deleted_at        DATETIME(6)  NULL,
    PRIMARY KEY (id),
    KEY idx_account_home_school (home_school_id),
    UNIQUE KEY idx_account_phone_hmac (phone_hmac_index)
) ENGINE = InnoDB COMMENT 'USER_OWNED：归属由 user_id/home_school 校验，不受客户端 schoolId 影响';

CREATE TABLE credential (
    account_id        BINARY(16)   NOT NULL,
    kind              VARCHAR(24)  NOT NULL COMMENT 'PASSWORD/TOTP/OAUTH',
    digest            VARBINARY(256) NOT NULL COMMENT 'BCrypt 摘要，禁止进入日志与契约',
    rotated_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (account_id, kind),
    CONSTRAINT fk_credential_account FOREIGN KEY (account_id) REFERENCES account (id)
) ENGINE = InnoDB COMMENT 'USER_OWNED append-friendly：只增改摘要，不存明文';

CREATE TABLE tenant_membership (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL COMMENT '被授权可访问的学校',
    account_id        BINARY(16)   NOT NULL,
    role              VARCHAR(32)  NOT NULL COMMENT 'STUDENT/MODERATOR/SCHOOL_ADMIN/PLATFORM_ADMIN/FINANCE_OPERATOR',
    granted_by        BINARY(16)   NULL,
    granted_at        DATETIME(6)  NOT NULL,
    revoked_at        DATETIME(6)  NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_membership (tenant_id, account_id, role),
    KEY idx_membership_account (account_id),
    KEY idx_membership_tenant (tenant_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：切校与角色判定的唯一依据';

CREATE TABLE device_session (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    account_id        BINARY(16)   NOT NULL,
    device_fingerprint VARCHAR(128) NOT NULL,
    refresh_token_hash CHAR(64)    NOT NULL COMMENT '只存 SHA-256，明文仅签发时返回一次',
    parent_session_id BINARY(16)   NULL COMMENT '轮换链，用于重放检测后撤销整族',
    family_id         BINARY(16)   NOT NULL COMMENT '同一条登录族；重放时整族撤销',
    client_minimum_version VARCHAR(32) NULL COMMENT '强更判定用',
    issued_at         DATETIME(6)  NOT NULL,
    expires_at        DATETIME(6)  NOT NULL,
    rotated_at        DATETIME(6)  NULL,
    revoked_at        DATETIME(6)  NULL,
    revoke_reason     VARCHAR(64)  NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_session_refresh (refresh_token_hash),
    KEY idx_session_family (family_id),
    KEY idx_session_account (tenant_id, account_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：Refresh Token 轮换与重放吊销的事实表';

CREATE TABLE student_verification (
    id                    BINARY(16)   NOT NULL,
    tenant_id             BIGINT   NOT NULL,
    account_id            BINARY(16)   NOT NULL,
    status                VARCHAR(16)  NOT NULL COMMENT 'PENDING/VERIFIED/REJECTED/EXPIRED/REVOKED',
    verification_type     VARCHAR(32)  NOT NULL COMMENT 'STUDENT_ID/Education_Record/OCR_MANUAL',
    verification_source   VARCHAR(32)  NOT NULL COMMENT 'SELF_APPLY/REGISTRY_IMPORT/ADMIN_GRANT',
    student_number_digest VARBINARY(512) NOT NULL COMMENT '学号密文',
    student_number_hmac   CHAR(64)     NOT NULL COMMENT 'HMAC 索引，同校唯一',
    evidence_object_key   VARCHAR(256) NULL COMMENT '证明材料走独立 ACL，只有签名 URL 可见',
    applied_at            DATETIME(6)  NOT NULL,
    verified_at           DATETIME(6)  NULL,
    expires_at            DATETIME(6)  NULL,
    revoked_at            DATETIME(6)  NULL,
    reviewer_id           BINARY(16)   NULL,
    reviewed_at           DATETIME(6)  NULL,
    review_reason         VARCHAR(512) NULL,
    policy_version        BIGINT       NOT NULL DEFAULT 1,
    version               BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_verification_number (tenant_id, student_number_hmac),
    KEY idx_verification_account (account_id, status),
    KEY idx_verification_tenant (tenant_id, status)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：认证状态历史不得覆盖，驳回/撤销保留原记录';

CREATE TABLE access_policy_change (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    from_mode         VARCHAR(32)  NOT NULL,
    to_mode           VARCHAR(32)  NOT NULL,
    policy_version    BIGINT       NOT NULL,
    operator_id       BINARY(16)   NOT NULL,
    reason            VARCHAR(512) NOT NULL,
    changed_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_policy_change (tenant_id, policy_version)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append-only：策略版本必须可追溯，缓存失效与 ES 重建依据';

-- ------------------------------------------------------------------ 内容 / 社交
CREATE TABLE content (
    id                     BINARY(16)   NOT NULL,
    tenant_id              BIGINT   NOT NULL,
    author_id              BINARY(16)   NOT NULL,
    kind                   VARCHAR(24)  NOT NULL COMMENT 'POST/LOST_AND_FOUND/DRAFT/ANNOUNCEMENT',
    state                  VARCHAR(24)  NOT NULL COMMENT 'DRAFT/PUBLISHED/UNDER_REVIEW/HIDDEN/DELETED/ARCHIVED',
    board_id               BINARY(16)   NULL,
    title                  VARCHAR(200) NULL,
    body_ciphertext        LONGBLOB     NULL COMMENT '正文密文；被策略拒绝时不得解密',
    visibility             VARCHAR(24)  NOT NULL COMMENT 'PUBLIC/SCHOOL_ONLY/PRIVATE/FRIENDS_ONLY',
    anonymous              TINYINT(1)   NOT NULL DEFAULT 0,
    author_pseudonym_id    BINARY(16)   NULL COMMENT '匿名对外稳定别名，绝不暴露真实 author_id',
    author_verification    VARCHAR(16)  NOT NULL COMMENT '发布时固化的作者认证状态',
    author_verification_school_id BIGINT NULL,
    policy_version         BIGINT       NOT NULL COMMENT '发布时策略版本，immutable visibility snapshot',
    reply_policy           VARCHAR(16)  NOT NULL DEFAULT 'ANYONE' COMMENT 'ANYONE/FOLLOWERS/VERIFIED/NONE',
    pinned                 TINYINT(1)   NOT NULL DEFAULT 0,
    repost_of              BINARY(16)   NULL,
    version                BIGINT       NOT NULL DEFAULT 1,
    published_at           DATETIME(6)  NULL,
    created_at             DATETIME(6)  NOT NULL,
    updated_at             DATETIME(6)  NOT NULL,
    deleted_at             DATETIME(6)  NULL,
    PRIMARY KEY (id),
    KEY idx_content_tenant_state (tenant_id, state, id),
    KEY idx_content_author (author_id, id),
    KEY idx_content_board (board_id, state, id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：内容事实归属学校，不由请求参数覆盖';

CREATE TABLE content_media (
    content_id        BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    media_id          BINARY(16)   NOT NULL,
    position          INT          NOT NULL,
    PRIMARY KEY (content_id, media_id),
    KEY idx_content_media_tenant (tenant_id, content_id),
    KEY idx_content_media_media (media_id)
) ENGINE = InnoDB;

CREATE TABLE media_object (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    owner_id          BINARY(16)   NOT NULL,
    object_key        VARCHAR(512) NOT NULL,
    mime_type         VARCHAR(64)  NOT NULL,
    byte_size         BIGINT       NOT NULL,
    sha256            CHAR(64)     NOT NULL,
    magic_sniffed     VARCHAR(64)  NOT NULL COMMENT '服务端魔数结果，用于拒绝伪装扩展名',
    moderation_state  VARCHAR(24)  NOT NULL COMMENT 'PENDING/APPROVED/REJECTED',
    quarantine        TINYINT(1)   NOT NULL DEFAULT 0,
    retention_until   DATETIME(6)  NULL,
    created_at        DATETIME(6)  NOT NULL,
    deleted_at        DATETIME(6)  NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_media_object_key (object_key),
    KEY idx_media_owner (tenant_id, owner_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE content_comment (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    content_id        BINARY(16)   NOT NULL,
    parent_id         BINARY(16)   NULL COMMENT '楼中楼父评论',
    root_id           BINARY(16)   NULL,
    author_id         BINARY(16)   NOT NULL,
    body_ciphertext   LONGBLOB     NOT NULL,
    anonymous         TINYINT(1)   NOT NULL DEFAULT 0,
    author_pseudonym_id BINARY(16) NULL,
    author_verification VARCHAR(16) NOT NULL,
    author_verification_school_id BIGINT NULL,
    policy_version    BIGINT       NOT NULL,
    state             VARCHAR(16)  NOT NULL COMMENT 'PUBLISHED/HIDDEN/DELETED',
    reply_to_account_id BINARY(16) NULL,
    mention_ciphertext LONGBLOB    NULL,
    created_at        DATETIME(6)  NOT NULL,
    deleted_at        DATETIME(6)  NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    KEY idx_comment_content (content_id, parent_id, id),
    KEY idx_comment_tenant (tenant_id, id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：评论继承内容的访问快照，判定与正文一致';

CREATE TABLE content_reaction (
    tenant_id         BIGINT   NOT NULL,
    account_id        BINARY(16)   NOT NULL,
    target_type       VARCHAR(16)  NOT NULL COMMENT 'CONTENT/COMMENT',
    target_id         BINARY(16)   NOT NULL,
    kind              VARCHAR(16)  NOT NULL COMMENT 'LIKE/FAVORITE/REPOST/THANKS',
    idempotency_key   VARCHAR(128) NOT NULL,
    created_at        DATETIME(6)  NOT NULL,
    revoked_at        DATETIME(6)  NULL,
    PRIMARY KEY (idempotency_key),
    UNIQUE KEY uk_reaction (account_id, target_type, target_id, kind),
    KEY idx_reaction_target (target_type, target_id, kind)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：反应事实表，计数由事实派生，不做读改写';

CREATE TABLE favorite_folder (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    account_id        BINARY(16)   NOT NULL,
    name              VARCHAR(64)  NOT NULL,
    visibility        VARCHAR(16)  NOT NULL DEFAULT 'PRIVATE' COMMENT 'PRIVATE/PUBLIC',
    created_at        DATETIME(6)  NOT NULL,
    deleted_at        DATETIME(6)  NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    KEY idx_folder_account (account_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE favorite_item (
    folder_id         BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    content_id        BINARY(16)   NOT NULL,
    created_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (folder_id, content_id),
    KEY idx_favorite_tenant (tenant_id, folder_id),
    KEY idx_favorite_content (content_id)
) ENGINE = InnoDB;

CREATE TABLE content_report (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    reporter_id       BINARY(16)   NOT NULL,
    target_type       VARCHAR(16)  NOT NULL,
    target_id         BINARY(16)   NOT NULL,
    reason_code       VARCHAR(32)  NOT NULL,
    detail            VARCHAR(1024) NULL,
    state             VARCHAR(16)  NOT NULL COMMENT 'OPEN/UPHELD/REJECTED',
    handler_id        BINARY(16)   NULL,
    handled_at        DATETIME(6)  NULL,
    created_at        DATETIME(6)  NOT NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    KEY idx_report_state (tenant_id, state, created_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE conversation (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL COMMENT '会话以发起方租户登记，跨校会话必须显式授权',
    participant_a     BINARY(16)   NOT NULL,
    participant_b     BINARY(16)   NOT NULL,
    last_message_id   BINARY(16)   NULL,
    last_message_at   DATETIME(6)  NULL,
    created_at        DATETIME(6)  NOT NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_conversation_pair (participant_a, participant_b),
    KEY idx_conversation_tenant (tenant_id, last_message_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE direct_message (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    conversation_id   BINARY(16)   NOT NULL,
    sender_id         BINARY(16)   NOT NULL,
    body_ciphertext   LONGBLOB     NOT NULL,
    media_id          BINARY(16)   NULL,
    client_message_id VARCHAR(64)  NOT NULL COMMENT '客户端幂等键，弱网重试不产生第二条事实',
    delivered_at      DATETIME(6)  NULL,
    read_at           DATETIME(6)  NULL,
    recalled_at       DATETIME(6)  NULL COMMENT '撤回只标记可见性，事实与审计保留',
    created_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_message_client (conversation_id, sender_id, client_message_id),
    KEY idx_message_conversation (conversation_id, id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE follow_fact (
    tenant_id         BIGINT   NOT NULL,
    follower_id       BINARY(16)   NOT NULL,
    followee_id       BINARY(16)   NOT NULL,
    created_at        DATETIME(6)  NOT NULL,
    revoked_at        DATETIME(6)  NULL,
    PRIMARY KEY (follower_id, followee_id),
    KEY idx_follow_followee (followee_id, revoked_at)
) ENGINE = InnoDB;

CREATE TABLE notification (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    recipient_id      BINARY(16)   NOT NULL,
    dedupe_key        VARCHAR(160) NOT NULL COMMENT 'actorId+action+targetId，不同操作者不得被合并',
    kind              VARCHAR(32)  NOT NULL,
    title_ciphertext  LONGBLOB     NULL,
    body_ciphertext   LONGBLOB     NULL COMMENT '正文必须已过内容访问判定后才写入',
    masked            TINYINT(1)   NOT NULL DEFAULT 0,
    target_type       VARCHAR(24)  NULL,
    target_id         BINARY(16)   NULL,
    read_at           DATETIME(6)  NULL,
    created_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_notification_dedupe (recipient_id, dedupe_key),
    KEY idx_notification_recipient (recipient_id, created_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE user_profile_privacy (
    account_id        BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    show_homepage_to  VARCHAR(24)  NOT NULL COMMENT 'ANYONE/SAME_SCHOOL/VERIFIED/FOLLOWERS',
    show_online_status TINYINT(1)  NOT NULL DEFAULT 1,
    show_history_to   VARCHAR(24)  NOT NULL,
    updated_at        DATETIME(6)  NOT NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (account_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：主页隐私服务端闭环，不依赖前端自觉';

-- ------------------------------------------------------------------ 交易
CREATE TABLE secondhand_listing (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    seller_id         BINARY(16)   NOT NULL,
    title             VARCHAR(200) NOT NULL,
    description_ciphertext LONGBLOB NULL,
    price_minor       BIGINT       NOT NULL,
    currency          CHAR(3)      NOT NULL DEFAULT 'CNY',
    free_gift         TINYINT(1)   NOT NULL DEFAULT 0,
    state             VARCHAR(24)  NOT NULL COMMENT 'DRAFT/LISTED/RESERVED/SOLD/REMOVED',
    tags              VARCHAR(512) NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    created_at        DATETIME(6)  NOT NULL,
    updated_at        DATETIME(6)  NOT NULL,
    deleted_at        DATETIME(6)  NULL,
    PRIMARY KEY (id),
    KEY idx_listing_tenant (tenant_id, state, id),
    KEY idx_listing_seller (seller_id, state)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE secondhand_order (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    listing_id        BINARY(16)   NOT NULL,
    buyer_id          BINARY(16)   NOT NULL,
    seller_id         BINARY(16)   NOT NULL,
    amount_minor      BIGINT       NOT NULL,
    currency          CHAR(3)      NOT NULL DEFAULT 'CNY',
    order_state       VARCHAR(24)  NOT NULL COMMENT 'CREATED/RESERVED/PAID/SHIPPED/COMPLETED/CANCELLED/CLOSED',
    payment_state     VARCHAR(32)  NOT NULL COMMENT 'UNPAID/AUTHORIZED/PAID/REFUND_REQUESTED/REFUNDED_PARTIAL/REFUNDED_FULL',
    shipping_state    VARCHAR(24)  NOT NULL COMMENT 'NOT_SHIPPED/SHIPPED/RECEIVED/RETURNED',
    escrow_state      VARCHAR(24)  NOT NULL COMMENT 'NONE/HELD/RELEASE_READY/RELEASED/REFUNDED',
    settlement_state  VARCHAR(32)  NOT NULL COMMENT 'NOT_SETTLED/SETTLEMENT_REQUESTED/SETTLED/SETTLEMENT_FAILED',
    refunded_minor    BIGINT       NOT NULL DEFAULT 0,
    shipped_at        DATETIME(6)  NULL,
    received_at       DATETIME(6)  NULL,
    auto_receive_at   DATETIME(6)  NULL COMMENT '超时自动确认时间点，由 worker 判定',
    version           BIGINT       NOT NULL DEFAULT 1,
    created_at        DATETIME(6)  NOT NULL,
    updated_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_sh_order_tenant (tenant_id, order_state, id),
    KEY idx_sh_order_buyer (buyer_id, id),
    KEY idx_sh_order_seller (seller_id, id),
    KEY idx_sh_order_auto (auto_receive_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：订单/支付/发货/担保/结算五个事实分离，禁止单枚举覆盖';

CREATE TABLE secondhand_settlement_fact (
    order_id          BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    settlement_type   VARCHAR(32)  NOT NULL COMMENT 'ESCROW_RELEASE/ESCROW_REFUND',
    business_event_id VARCHAR(160) NOT NULL COMMENT '唯一键：同一订单同一类型只成功一次',
    amount_minor      BIGINT       NOT NULL,
    currency          CHAR(3)      NOT NULL,
    requested_at      DATETIME(6)  NOT NULL,
    completed_at      DATETIME(6)  NULL,
    PRIMARY KEY (order_id, settlement_type),
    UNIQUE KEY uk_sh_settlement_event (business_event_id),
    KEY idx_sh_settlement_tenant (tenant_id, requested_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append-only：放款/退款事实不得覆盖';

CREATE TABLE arbitration_case (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    order_id          BINARY(16)   NOT NULL,
    order_kind        VARCHAR(24)  NOT NULL COMMENT 'SECONDHAND/ERRAND',
    initiator_id      BINARY(16)   NOT NULL,
    state             VARCHAR(24)  NOT NULL COMMENT 'OPEN/AWAITING_EVIDENCE/ADJUDICATED/CLOSED',
    claim             VARCHAR(1024) NOT NULL,
    evidence_json_ciphertext LONGBLOB NULL COMMENT '举证材料密文，PII 不得进日志',
    ruling            VARCHAR(24)  NULL COMMENT 'CONTINUE/REFUND/PARTIAL_REFUND/RELEASE',
    ruling_reason     VARCHAR(1024) NULL,
    adjudicator_id    BINARY(16)   NULL,
    adjudicated_at    DATETIME(6)  NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    created_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_arbitration_state (tenant_id, state, created_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE errand_order (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    requester_id      BINARY(16)   NOT NULL,
    rider_id          BINARY(16)   NULL,
    service_type      VARCHAR(32)  NOT NULL COMMENT 'DELIVERY/QUEUE/PROXY_BUY/OTHER',
    fee_minor         BIGINT       NOT NULL,
    currency          CHAR(3)      NOT NULL DEFAULT 'CNY',
    rider_income_minor BIGINT      NOT NULL DEFAULT 0,
    platform_fee_minor BIGINT      NOT NULL DEFAULT 0,
    order_state       VARCHAR(24)  NOT NULL COMMENT 'CREATED/PAID/ACCEPTED/PICKED_UP/DELIVERED/COMPLETED/CANCELLED/EXPIRED',
    payment_state     VARCHAR(24)  NOT NULL COMMENT 'UNPAID/PAID/REFUNDED_PARTIAL/REFUNDED_FULL',
    settlement_state  VARCHAR(32)  NOT NULL COMMENT 'NOT_SETTLED/SETTLEMENT_REQUESTED/SETTLED/SETTLEMENT_FAILED',
    pickup_code       VARBINARY(256) NULL COMMENT '取货码密文',
    accept_deadline_at DATETIME(6) NULL,
    due_at            DATETIME(6)  NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    created_at        DATETIME(6)  NOT NULL,
    updated_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_errand_open (tenant_id, order_state, created_at),
    KEY idx_errand_rider (rider_id, order_state),
    KEY idx_errand_deadline (accept_deadline_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED';

CREATE TABLE errand_rider_profile (
    account_id        BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    qualification_level VARCHAR(16) NOT NULL COMMENT 'BASIC/VERIFIED/PRO',
    allowed_zone      VARCHAR(64)  NULL,
    active_from       TIME         NULL,
    active_to         TIME         NULL,
    approved_at       DATETIME(6)  NULL,
    approved_by       BINARY(16)   NULL,
    suspended_until   DATETIME(6)  NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (account_id),
    KEY idx_rider_tenant (tenant_id, qualification_level)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：骑手资质与接单时段；余额只在 money_ledger 里';

CREATE TABLE errand_settlement_fact (
    order_id          BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    settlement_type   VARCHAR(32)  NOT NULL COMMENT 'RIDER_EARNING/RIDER_DEBIT',
    business_event_id VARCHAR(160) NOT NULL,
    amount_minor      BIGINT       NOT NULL,
    currency          CHAR(3)      NOT NULL,
    requested_at      DATETIME(6)  NOT NULL,
    completed_at      DATETIME(6)  NULL,
    PRIMARY KEY (order_id, settlement_type),
    UNIQUE KEY uk_errand_settlement_event (business_event_id),
    KEY idx_errand_settlement_tenant (tenant_id, requested_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append-only：(order_id, settlement_type) 唯一键防重复入账';

CREATE TABLE logistics_event (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT   NOT NULL,
    order_id          BINARY(16)   NOT NULL,
    provider          VARCHAR(32)  NOT NULL,
    tracking_no_ciphertext VARBINARY(512) NULL,
    event_code        VARCHAR(32)  NOT NULL,
    occurred_at       DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_logistics_order (order_id, occurred_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append-only';
