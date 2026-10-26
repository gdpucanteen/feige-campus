-- V101__errand_rating.sql
-- P0-1 跑腿订单双向评价（对标美团评价闭环的校园口径）：
--   * append-only：一行 = 一个参与方对一张完结订单的一次评价，不可改不可删（争议走管理端裁决链）；
--   * 双向独立：发单人评骑手（rater_role=POSTER）、骑手评发单人（RIDER），唯一键 (order_id, rater_account_id)
--     一人一单只能评一次；
--   * 互不可见：对方评价在"自己也提交了评价"或"评价窗口（完结后 7 天）关闭"之前不下发——防报复差评；
--   * 星级 1-5；标签取服务端封闭词表（POSTER/RIDER 各一组），comment 可选 ≤200 字并过敏感词扫描。

CREATE TABLE errand_rating (
    id                 BINARY(16)   NOT NULL,
    tenant_id          BIGINT       NOT NULL,
    order_id           BINARY(16)   NOT NULL,
    rater_account_id   BINARY(16)   NOT NULL COMMENT '评价人（订单参与方：发单人或接单骑手）',
    ratee_account_id   BINARY(16)   NOT NULL COMMENT '被评人',
    rater_role         VARCHAR(16)  NOT NULL COMMENT 'POSTER=发单人评骑手 / RIDER=骑手评发单人',
    stars              INT          NOT NULL COMMENT '星级 1-5',
    tags               VARCHAR(255) NULL     COMMENT '服务端词表标签，逗号分隔，≤5 个',
    comment            VARCHAR(200) NULL     COMMENT '可选文字评价（已过敏感词扫描）',
    created_at         DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_errand_rating_order_rater (order_id, rater_account_id),
    KEY idx_errand_rating_ratee (tenant_id, ratee_account_id, created_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：跑腿订单双向评价事实（append-only）';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('errand_rating', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V101__errand_rating.sql');
