-- =====================================================================================
-- V43 二手闲置商品审核流：发布可配置进入"待审核"，审核决策留 append-only 记录
--
-- 对应《二手闲置V2执行实施文档》§1.2/§2.3（商品状态机：待审核→在售/审核拒绝）与
-- 阶段 5.8（商品审核策略由后台全局设置配置）。
--
-- 设计事实：
--   * 审核开关在 secondhand_global_setting.settings_json 的 moderation.reviewEnabled
--     （本迁移不加列——JSON 配置组由领域/编解码同步交付）；开关关闭 = 发布即上架，
--     与 V18 以来的现网行为完全一致；
--   * secondhand_listing.state 扩展 REVIEWING/REJECTED（语义在聚合与契约里，不在库层枚举）；
--   * 审核决策是"商品上的一次恰好事实"：同一次决策重放由 listing 状态 CAS 拒绝，
--     每次落库的决策行本身 append-only、不可改写（谁、何时、准了什么、为什么）；
--   * REVIEWING/REJECTED 不占卖家在线额度（额度口径仍是 ON_SALE/LOCKED，见 V41 注释）。
-- =====================================================================================

CREATE TABLE secondhand_listing_review (
    id            BINARY(16)   NOT NULL,
    tenant_id     BIGINT       NOT NULL,
    listing_id    BINARY(16)   NOT NULL,
    reviewer_id   BINARY(16)   NOT NULL COMMENT '审核人（管理员）；自动审核场景为系统执行者',
    decision      VARCHAR(16)  NOT NULL COMMENT 'APPROVE/REJECT',
    reason        VARCHAR(200) NULL COMMENT '驳回理由（REJECT 必填）；通过可不填',
    decision_at   DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_listing_review_listing (tenant_id, listing_id, decision_at)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED append_only：二手商品审核决策记录，只增不改';

INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_listing_review', 'TENANT_OWNED', 'tenant_id', NULL, 1, NULL,
     NULL, NULL, 'commerce', 'V43__secondhand_listing_review.sql');
