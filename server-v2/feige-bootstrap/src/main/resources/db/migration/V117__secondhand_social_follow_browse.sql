-- =====================================================================================
-- V117 二手社交：关注卖家 + 浏览足迹
--
-- 设计口径：
--   * seller_follow：买家对卖家的关注关系。与社交域 follow_fact（内容关注/互关）分开——
--     二手关注只承载"我想看这个卖家的上新"，不复用社交关注的好友/请求态语义。
--     关系幂等：(follower_id, seller_id) 唯一，重复关注走 INSERT ... ON DUPLICATE KEY
--     静默吸收；取关按业务需要硬删（二手关注没有"取关后可回溯"的产品需求，区别于
--     follow_fact 的 revoked_at 软删）。
--   * browse_history：商品详情访问足迹。(user_id, listing_id) 唯一约束兜底 upsert：
--     首次访问 first_at=last_at=now；再次访问只推进 last_at。列表按 last_at 倒序、
--     去重按 listing（一行就是一个 listing）。
--   * 两表均 TENANT_OWNED：二手是学校内市场，跨校不能关注/不能看别校足迹；tenant_id
--     由服务端 ActiveTenant 写入，不信任请求体。
--
-- 不做的事：
--   * 不建关注数聚合表——计数直接 COUNT(follower_id)，卖家体量下无热点行。
--   * 不给 browse_history 建TTL/定时清理——清空接口由用户主动调；保留期不硬性截断。
-- =====================================================================================

-- ---------------------------------------------------------------- A. 关注卖家
CREATE TABLE seller_follow (
    id          BINARY(16)   NOT NULL,
    tenant_id   BIGINT       NOT NULL,
    follower_id BINARY(16)   NOT NULL COMMENT '关注人（买家）账号 ID',
    seller_id    BINARY(16)   NOT NULL COMMENT '被关注卖家账号 ID',
    created_at  DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_seller_follow_pair (follower_id, seller_id),
    KEY idx_seller_follow_seller (seller_id, created_at),
    KEY idx_seller_follow_tenant (tenant_id, follower_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：买家关注卖家关系；uk 兜底重复关注幂等';

-- ---------------------------------------------------------------- B. 浏览足迹
CREATE TABLE browse_history (
    id         BINARY(16)   NOT NULL,
    tenant_id  BIGINT       NOT NULL,
    user_id    BINARY(16)   NOT NULL COMMENT '浏览人账号 ID',
    listing_id BINARY(16)   NOT NULL COMMENT '被浏览的二手商品 ID',
    first_at   DATETIME(6)  NOT NULL COMMENT '首次浏览时间（upsert 时只写一次）',
    last_at    DATETIME(6)  NOT NULL COMMENT '最近浏览时间（每次访问推进）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_browse_user_listing (user_id, listing_id),
    KEY idx_browse_user_last (user_id, last_at),
    KEY idx_browse_tenant (tenant_id, user_id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：商品浏览足迹；uk 兜底 (user,listing) upsert 幂等';

-- ---------------------------------------------------------------- C. schema_catalog 登记
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('seller_follow', 'TENANT_OWNED', 'tenant_id', 'follower_id', 0, NULL,
     NULL, NULL, 'commerce', 'V117__secondhand_social_follow_browse.sql'),
    ('browse_history', 'TENANT_OWNED', 'tenant_id', 'user_id', 0, NULL,
     NULL, NULL, 'commerce', 'V117__secondhand_social_follow_browse.sql');
