-- V49: 二手买卖双方评价事实，与信用分事件账本独立保存。
CREATE TABLE secondhand_transaction_rating (
    id                 BINARY(16)   NOT NULL,
    tenant_id          BIGINT       NOT NULL,
    order_id           BINARY(16)   NOT NULL,
    rater_id           BINARY(16)   NOT NULL,
    ratee_id           BINARY(16)   NOT NULL,
    rated_side         VARCHAR(8)   NOT NULL COMMENT 'BUYER: 买家评价卖家；SELLER: 卖家评价买家',
    score              INT          NOT NULL COMMENT '综合评价分 0..100',
    communication      INT          NOT NULL COMMENT '沟通维度 0..100',
    item_accuracy      INT          NOT NULL COMMENT '描述相符维度 0..100',
    handoff             INT          NOT NULL COMMENT '交接履约维度 0..100',
    comment_text       VARCHAR(500) NULL COMMENT '可选文字评价；与信用分流水分离',
    created_at         DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sh_rating_order_rater (tenant_id, order_id, rater_id),
    UNIQUE KEY uk_sh_rating_order_side (tenant_id, order_id, rated_side),
    KEY idx_sh_rating_ratee (tenant_id, ratee_id, created_at),
    CONSTRAINT chk_sh_rating_side CHECK (rated_side IN ('BUYER', 'SELLER')),
    CONSTRAINT chk_sh_rating_scores CHECK (
        score BETWEEN 0 AND 100 AND communication BETWEEN 0 AND 100
        AND item_accuracy BETWEEN 0 AND 100 AND handoff BETWEEN 0 AND 100
    )
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append_only：二手交易参与者评价事实，不自动修改信用分';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_transaction_rating', 'TENANT_OWNED', 'tenant_id', NULL, 1, 'comment_text',
     NULL, NULL, 'commerce', 'V49__secondhand_transaction_ratings.sql');