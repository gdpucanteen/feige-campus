-- =====================================================================================
-- V41 二手闲置 V2 批次：配额/会员/信用分/全局设置 + 商品匿名发布 + IM 商品绑定与 90 天销毁
--
-- 对应《二手闲置 V2 执行实施文档》(docs/二手闲置V2执行实施文档-2026-09-30.md) 阶段 3/4 的落库部分。
-- 五张新表全部当轮交付读写路径（schema_catalog 孤儿表上限为 0）：
--   * secondhand_global_setting      后台全局设置（额度/会员产品/毕业季/IM 保留），单行/租户、版本化；
--   * secondhand_membership_entitlement  会员权益：PENDING=待支付，PAYMENT_SUCCEEDED 回执激活恰好一次；
--   * secondhand_credit_score        100 分制信用分（与买家评价分开展示）；
--   * secondhand_credit_event        加减分事件，append_only，消费至少一次、dedupe_key 幂等；
--   * secondhand_im_destroy_audit    IM 保留期满销毁的审计元数据，append_only，正文不可恢复。
-- 三处列变更（均落在已登记表上，不改历史列含义，无新 *_ciphertext 列）：
--   * secondhand_listing.anonymous   匿名发布：前台展示稳定别名，后台按权限实名追溯；
--   * conversation.listing_id        商品咨询会话绑定商品 ID（二手 IM 复用论坛会话，不建平行消息表）；
--   * direct_message.destroyed_at    保留期满自动销毁的事实标记；非 NULL 即正文与附件已不可恢复。
-- 沿用 V13/V21/V26 口径：ALTER 落在已登记表上不需要新的 schema_catalog 登记；
-- 新列一律可空或带默认值，不做编造性回填。
-- =====================================================================================

-- ---------------------------------------------------------------- A. 商品匿名发布
ALTER TABLE secondhand_listing
    ADD COLUMN anonymous TINYINT(1) NOT NULL DEFAULT 0
        COMMENT '匿名发布：前台展示服务端按 (卖家,学校) 生成的稳定别名；匿名不绕过权限、风控与审计';

-- ---------------------------------------------------------------- B. 会话绑定商品 + 消息销毁标记
ALTER TABLE conversation
    ADD COLUMN listing_id BINARY(16) NULL
        COMMENT '商品咨询会话绑定的二手商品；NULL=普通会话。商品下架/售罄不删除会话，仍按保留期处理',
    ADD KEY idx_conversation_listing (listing_id);

ALTER TABLE direct_message
    ADD COLUMN destroyed_at DATETIME(6) NULL
        COMMENT '保留期满自动销毁时间；非 NULL 时 body_ciphertext 与 media_id 已被清空且不可恢复'
        AFTER recalled_at,
    ADD KEY idx_message_destroy_scan (created_at);

-- ---------------------------------------------------------------- C. 全局设置（单行/租户，版本化）
CREATE TABLE secondhand_global_setting (
    id            BINARY(16)   NOT NULL,
    tenant_id     BIGINT       NOT NULL,
    settings_json JSON         NOT NULL COMMENT '四组配置：quota/membership/graduationSeason/imRetention',
    version       INT          NOT NULL DEFAULT 1 COMMENT '配置版本，乐观锁依据，每次成功更新 +1',
    updated_by    BINARY(16)   NOT NULL COMMENT '最近一次更新的操作者（管理员）',
    created_at    DATETIME(6)  NOT NULL,
    updated_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_setting_tenant (tenant_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：二手闲置全局设置，单行/租户；读取失败时权限与收费操作 fail-closed';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_global_setting', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V41__secondhand_quota_membership_credit.sql');

-- ---------------------------------------------------------------- D. 会员权益
CREATE TABLE secondhand_membership_entitlement (
    id                BINARY(16)   NOT NULL,
    tenant_id         BIGINT       NOT NULL,
    user_id           BINARY(16)   NOT NULL,
    plan_code         VARCHAR(16)  NOT NULL COMMENT 'MONTHLY/QUARTERLY/SEMESTER/YEARLY',
    plan_duration_days INT         NOT NULL COMMENT '购买时快照的权益时长（天）：配置后改时长不影响在途权益',
    status            VARCHAR(16)  NOT NULL COMMENT 'PENDING/ACTIVE/EXPIRED/CANCELLED',
    price_minor       BIGINT       NOT NULL,
    currency          CHAR(3)      NOT NULL DEFAULT 'CNY',
    bonus_quota       INT          NOT NULL COMMENT '购买时快照的会员在线商品加成额度（配置驱动）',
    starts_at         DATETIME(6)  NULL COMMENT 'ACTIVE 起始时间；PENDING 时为 NULL',
    expires_at        DATETIME(6)  NULL,
    payment_order_id  BINARY(16)   NULL COMMENT '关联支付单；PAYMENT_SUCCEEDED 回执按它幂等激活',
    activated_at      DATETIME(6)  NULL,
    version           BIGINT       NOT NULL DEFAULT 1,
    created_at        DATETIME(6)  NOT NULL,
    updated_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_entitlement_payment (payment_order_id),
    KEY idx_entitlement_user (tenant_id, user_id, status)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：二手会员权益；一个支付单至多激活一份权益，重复回调不重复开通';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_membership_entitlement', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V41__secondhand_quota_membership_credit.sql');

-- ---------------------------------------------------------------- E. 信用分与加减分事件
CREATE TABLE secondhand_credit_score (
    id            BINARY(16)   NOT NULL,
    tenant_id     BIGINT       NOT NULL,
    user_id       BINARY(16)   NOT NULL,
    score         INT          NOT NULL DEFAULT 100 COMMENT '100 分制初始分；数据不足时前端显示"暂无足够交易数据"',
    version       BIGINT       NOT NULL DEFAULT 1,
    created_at    DATETIME(6)  NOT NULL,
    updated_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_credit_score_user (tenant_id, user_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：二手信用分，交易事件驱动计算；与买家评价分开展示';

CREATE TABLE secondhand_credit_event (
    id             BINARY(16)   NOT NULL,
    tenant_id      BIGINT       NOT NULL,
    user_id        BINARY(16)   NOT NULL,
    delta          INT          NOT NULL COMMENT '本事件的加减分值，正加负减',
    reason_code    VARCHAR(64)  NOT NULL COMMENT '事件原因码（配置目录），如 TRADE_COMPLETED/ARBITRATION_LOSS',
    source_type    VARCHAR(32)  NOT NULL COMMENT '事件来源类型',
    source_ref     VARCHAR(128) NOT NULL COMMENT '关联对象引用（订单号/案号等）',
    dedupe_key     VARCHAR(191) NOT NULL COMMENT '幂等键：同一事实只计一次分，事件重放安全',
    rule_version   INT          NOT NULL DEFAULT 1 COMMENT '计分规则版本（后台可配置）',
    created_at     DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_credit_event_dedupe (tenant_id, dedupe_key),
    KEY idx_credit_event_user (tenant_id, user_id, created_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append_only：信用加减分事件；至少一次投递 + dedupe_key 幂等';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_credit_score', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V41__secondhand_quota_membership_credit.sql'),
    ('secondhand_credit_event', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V41__secondhand_quota_membership_credit.sql');

-- ---------------------------------------------------------------- F. IM 销毁审计
CREATE TABLE secondhand_im_destroy_audit (
    id              BINARY(16)   NOT NULL,
    tenant_id       BIGINT       NOT NULL,
    conversation_id BINARY(16)   NOT NULL,
    message_id      BINARY(16)   NOT NULL,
    listing_id      BINARY(16)   NULL COMMENT '销毁时会话绑定的商品（审计元数据）',
    destroyed_at    DATETIME(6)  NOT NULL,
    batch_no        VARCHAR(64)  NOT NULL COMMENT '销毁任务批次号：分片执行、可重试、可观测',
    PRIMARY KEY (id),
    UNIQUE KEY uk_destroy_message (message_id),
    KEY idx_destroy_batch (tenant_id, batch_no)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append_only：IM 保留期满销毁审计；只留销毁事实，正文不可恢复';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_im_destroy_audit', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V41__secondhand_quota_membership_credit.sql');
