-- =====================================================================================
-- V131 二手议价（secondhand_offer）
--
-- 买家对在售商品发起还价，卖家接受/拒绝；接受后的报价可在下单时抵扣商品价（见订单集成）。
-- 口径：
--   * 一人一商品同时只有一张有效报价（PENDING/ACCEPTED）；用生成列 active_buyer 做唯一键，
--     历史终态行（REJECTED/CANCELLED/EXPIRED/CONSUMED）不参与唯一性。
--   * 报价有效期 24h；卖家接受后延长到接受时刻 + 2h，给买家留出下单窗口。
--   * 只记录议价事实，不移动资金；下单时由订单服务校验并单次消费（CONSUMED + order_id）。
--   * 报价金额必须低于商品价、且大于 0（由领域/服务校验，表只存事实）。
--   * 消息 ≤200 字；报价金额是整数分。
-- =====================================================================================

CREATE TABLE secondhand_offer (
    id             BINARY(16)   NOT NULL COMMENT '报价 ID（UUIDv7）',
    tenant_id      BIGINT       NOT NULL COMMENT '归属学校',
    listing_id     BINARY(16)   NOT NULL COMMENT '商品 ID',
    buyer_id       BINARY(16)   NOT NULL COMMENT '买家账号 ID',
    seller_id      BINARY(16)   NOT NULL COMMENT '卖家账号 ID（商品归属快照）',
    amount_minor   BIGINT       NOT NULL COMMENT '报价金额（最小货币单位分）',
    currency       CHAR(3)      NOT NULL DEFAULT 'CNY',
    message        VARCHAR(200) NULL COMMENT '买家留言',
    state          VARCHAR(16)  NOT NULL COMMENT 'PENDING/ACCEPTED/REJECTED/CANCELLED/EXPIRED/CONSUMED',
    created_at     DATETIME(6)  NOT NULL,
    updated_at     DATETIME(6)  NOT NULL,
    expires_at     DATETIME(6)  NOT NULL,
    responded_at   DATETIME(6)  NULL,
    order_id       BINARY(16)   NULL COMMENT '消费该报价的订单 ID；仅 CONSUMED 有值',
    version        BIGINT       NOT NULL DEFAULT 1,
    active_buyer   BINARY(16) GENERATED ALWAYS AS (
        CASE WHEN state IN ('PENDING', 'ACCEPTED') THEN buyer_id ELSE NULL END
    ) STORED COMMENT '有效报价的唯一键载体：终态行落 NULL，不占唯一位',
    PRIMARY KEY (id),
    UNIQUE KEY uk_offer_active (listing_id, active_buyer),
    KEY idx_offer_buyer (tenant_id, buyer_id, id),
    KEY idx_offer_seller (tenant_id, seller_id, state, id),
    KEY idx_offer_expiry (state, expires_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：二手议价事实（一人一商品一张有效报价）';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only,
                            pii_columns, retention_days, tenant_nullable_reason, owner_team,
                            created_by_migration)
VALUES ('secondhand_offer', 'TENANT_OWNED', 'tenant_id', 'buyer_id', 0, NULL, NULL,
        NULL, 'commerce', 'V131__secondhand_offer.sql');
